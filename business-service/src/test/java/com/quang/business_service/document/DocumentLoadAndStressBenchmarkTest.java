package com.quang.business_service.document;

import com.quang.business_service.client.IdentityUserClient;
import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.repository.*;
import com.quang.business_service.document.service.DocumentGenerationService;
import com.quang.business_service.document.service.TemplateManagementService;
import com.quang.business_service.document.worker.DocxGenerationWorker;
import com.quang.business_service.document.worker.PdfConversionWorker;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

// Phase 8B + 8C Integration Benchmark:
// Chạy tải đồng thời thực tế trên MySQL 8.4 + MinIO thật + Gotenberg 8 thật, đo p50/p95/p99, throughput,
// kiểm chứng 0 lỗi concurrency / 0 deadlock / 0 duplicate artifact và xác minh Micrometer DocumentMetrics.
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class DocumentLoadAndStressBenchmarkTest {

    private static final String BUCKET = "phase8b-bench-bucket";

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_phase8b_db")
            .withUsername("test")
            .withPassword("test");

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("cgr.dev/chainguard/minio:latest")
            .withCommand("server", "/data")
            .withEnv("MINIO_ROOT_USER", "minioadmin")
            .withEnv("MINIO_ROOT_PASSWORD", "minioadmin")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    @Container
    static final GenericContainer<?> GOTENBERG = new GenericContainer<>("gotenberg/gotenberg:8")
            .withExposedPorts(3000)
            .waitingFor(Wait.forHttp("/health").forPort(3000).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);

        registry.add("aws.region", () -> "us-east-1");
        registry.add("aws.access-key", () -> "minioadmin");
        registry.add("aws.secret-key", () -> "minioadmin");
        registry.add("aws.s3.bucket", () -> BUCKET);
        registry.add("aws.s3.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("aws.s3.path-style-access", () -> "true");
        registry.add("aws.s3.sse-enabled", () -> "false");
        registry.add("gotenberg.base-url", () -> "http://" + GOTENBERG.getHost() + ":" + GOTENBERG.getMappedPort(3000));
    }

    @Autowired S3Client s3Client;
    @Autowired TemplateManagementService templateManagementService;
    @Autowired DocumentGenerationService generationService;
    @Autowired DocxGenerationWorker docxWorker;
    @Autowired PdfConversionWorker pdfWorker;
    @Autowired MeterRegistry meterRegistry;

    @Autowired DocumentTemplateRepository templateRepository;
    @Autowired GeneratedDocumentRepository documentRepository;
    @Autowired ConversionJobRepository jobRepository;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired DocumentAuditLogRepository auditLogRepository;

    @MockitoBean IdentityUserClient identityUserClient;
    @MockitoBean KafkaTemplate<String, Object> kafkaTemplate;
    @MockitoBean JwtDecoder jwtDecoder;

    @BeforeEach
    void setUp() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(BUCKET).build());
        } catch (S3Exception ex) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
        }
        auditLogRepository.deleteAll();
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();
        authenticate("sub-bench", "bench_maker", "ROLE_ADMIN", "ROLE_MAKER");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void concurrentLoadBenchmarkMeasuresRealLatencyThroughputAndPrometheusMetrics() throws Exception {
        Map<String, Object> config = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customerName", "creditLimit")),
                "formattingConfig", Map.of(
                        "creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd", "wordsField", "credit_limit_words")));
        TemplateArtifactSummaryResponse draft = templateManagementService.uploadTemplate(
                "MARGIN_CONTRACT", "Benchmark Template", null, false,
                "DECLARATIVE_V1", config, createSampleDocx(), "bench.docx");
        templateManagementService.publishTemplate(draft.getId());

        int totalDocs = 12;
        int concurrency = 6;
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);

        // 1. Concurrent API Submit (12 documents, 6 threads song song trên MySQL 8.4)
        List<Long> submitLatenciesMs = Collections.synchronizedList(new ArrayList<>());
        List<String> docIds = Collections.synchronizedList(new ArrayList<>());
        long submitWallStart = System.nanoTime();
        List<Future<?>> submitFutures = new ArrayList<>();
        for (int i = 0; i < totalDocs; i++) {
            final int idx = i;
            submitFutures.add(pool.submit(() -> {
                authenticate("sub-bench", "bench_maker", "ROLE_ADMIN", "ROLE_MAKER");
                long t0 = System.nanoTime();
                GenerateDocumentResponse resp = generationService.submitGenerationRequest(
                        GenerateDocumentRequest.builder()
                                .documentTypeCode("MARGIN_CONTRACT")
                                .businessRefId("BENCH-" + idx)
                                .ownerUserId("cust-" + idx)
                                .payload(Map.of("customerName", "Khách hàng Benchmark #" + idx, "creditLimit", 1_000_000_000L + idx * 10_000_000L))
                                .build(),
                        "idem-bench-" + idx);
                submitLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
                docIds.add(resp.getDocumentId());
            }));
        }
        for (Future<?> f : submitFutures) f.get(30, TimeUnit.SECONDS);
        long submitWallMs = (System.nanoTime() - submitWallStart) / 1_000_000L;
        assertEquals(totalDocs, docIds.size());

        // 2. Concurrent DOCX Rendering + MinIO Upload (6 threads song song)
        List<Long> docxLatenciesMs = Collections.synchronizedList(new ArrayList<>());
        List<ConversionJob> docxJobs = jobRepository.findAll().stream()
                .filter(j -> j.getJobType() == JobType.DOCX_GEN).toList();
        assertEquals(totalDocs, docxJobs.size());

        long docxWallStart = System.nanoTime();
        List<Future<?>> docxFutures = new ArrayList<>();
        for (ConversionJob j : docxJobs) {
            docxFutures.add(pool.submit(() -> {
                long t0 = System.nanoTime();
                docxWorker.processDocxJob(j.getId());
                docxLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
            }));
        }
        for (Future<?> f : docxFutures) f.get(60, TimeUnit.SECONDS);
        long docxWallMs = (System.nanoTime() - docxWallStart) / 1_000_000L;

        // 3. Concurrent PDF Conversion qua Gotenberg 8 thật (6 threads gọi song song -> Semaphore 3 giới hạn áp lực Gotenberg)
        List<Long> pdfLatenciesMs = Collections.synchronizedList(new ArrayList<>());
        List<ConversionJob> pdfJobs = jobRepository.findAll().stream()
                .filter(j -> j.getJobType() == JobType.PDF_CONVERT).toList();
        assertEquals(totalDocs, pdfJobs.size());

        long pdfWallStart = System.nanoTime();
        List<Future<?>> pdfFutures = new ArrayList<>();
        for (ConversionJob j : pdfJobs) {
            pdfFutures.add(pool.submit(() -> {
                long t0 = System.nanoTime();
                pdfWorker.processPdfJob(j.getId());
                pdfLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
            }));
        }
        for (Future<?> f : pdfFutures) f.get(120, TimeUnit.SECONDS);
        long pdfWallMs = (System.nanoTime() - pdfWallStart) / 1_000_000L;
        pool.shutdownNow();

        // 4. Xác minh 100% tài liệu COMPLETED, 0 lỗi, 0 duplicate artifact key
        List<GeneratedDocument> allDocs = documentRepository.findAll();
        assertEquals(totalDocs, allDocs.size());
        Set<String> uniquePdfKeys = new HashSet<>();
        for (GeneratedDocument d : allDocs) {
            assertEquals(ProcessingStatus.COMPLETED, d.getProcessingStatus(), "Doc chưa COMPLETED: " + d.getId());
            assertNotNull(d.getSnapshotSha256());
            assertNotNull(d.getPdfS3Key());
            assertTrue(uniquePdfKeys.add(d.getPdfS3Key()), "Trùng PDF key: " + d.getPdfS3Key());
        }

        // 5. Xác minh Micrometer DocumentMetrics (Phase 8C)
        assertTrue(meterRegistry.get("document_docx_rendered_total").counter().count() >= totalDocs);
        assertTrue(meterRegistry.get("document_pdf_converted_total").counter().count() >= totalDocs);
        assertNotNull(meterRegistry.find("document_outbox_pending_count").gauge());
        assertNotNull(meterRegistry.find("document_job_dead_letter_count").gauge());

        // 6. Ghi số liệu thực đo ra target/phase8b-benchmark-metrics.txt
        String report = String.format(
                "TotalDocs=%d, Concurrency=%d%n"
                        + "Submit: wall=%dms, throughput=%.2f req/s, p50=%dms, p95=%dms, p99=%dms%n"
                        + "DOCX+MinIO: wall=%dms, throughput=%.2f docs/s, p50=%dms, p95=%dms, p99=%dms%n"
                        + "PDF+Gotenberg8(sem=3): wall=%dms, throughput=%.2f docs/s, p50=%dms, p95=%dms, p99=%dms%n",
                totalDocs, concurrency,
                submitWallMs, totalDocs * 1000.0 / Math.max(1, submitWallMs), percentile(submitLatenciesMs, 50), percentile(submitLatenciesMs, 95), percentile(submitLatenciesMs, 99),
                docxWallMs, totalDocs * 1000.0 / Math.max(1, docxWallMs), percentile(docxLatenciesMs, 50), percentile(docxLatenciesMs, 95), percentile(docxLatenciesMs, 99),
                pdfWallMs, totalDocs * 1000.0 / Math.max(1, pdfWallMs), percentile(pdfLatenciesMs, 50), percentile(pdfLatenciesMs, 95), percentile(pdfLatenciesMs, 99));
        Path out = Path.of("target", "phase8b-benchmark-metrics.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
    }

    private long percentile(List<Long> values, int p) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int idx = Math.min(sorted.size() - 1, Math.max(0, (int) Math.ceil(p / 100.0 * sorted.size()) - 1));
        return sorted.get(idx);
    }

    private byte[] createSampleDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("HỢP ĐỒNG BENCHMARK — {{document_no}}");
            doc.createParagraph().createRun().setText("Khách hàng: {{customerName}} | Hạn mức: {{credit_limit_vnd}} ({{credit_limit_words}})");
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private void authenticate(String sub, String username, String... roles) {
        Jwt jwt = Jwt.withTokenValue("mock-jwt-" + sub).header("alg", "RS256").subject(sub)
                .claim("preferred_username", username).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        List<SimpleGrantedAuthority> auths = Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, username));
    }
}
