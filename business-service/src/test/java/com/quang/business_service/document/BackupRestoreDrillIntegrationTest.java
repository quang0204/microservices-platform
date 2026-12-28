package com.quang.business_service.document;

import com.quang.business_service.client.IdentityUserClient;
import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.DocumentDownloadResponse;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.ArtifactType;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.repository.*;
import com.quang.business_service.document.service.DocumentApprovalService;
import com.quang.business_service.document.service.DocumentDownloadService;
import com.quang.business_service.document.service.DocumentGenerationService;
import com.quang.business_service.document.service.TemplateManagementService;
import com.quang.business_service.document.worker.DocxGenerationWorker;
import com.quang.business_service.document.worker.PdfConversionWorker;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

// Phase 8D — Restore Drill Integration Test thực tế trên MySQL 8.4 (mysqldump/mysql) + MinIO thật + Gotenberg 8 thật:
// Sinh hợp đồng -> Backup MySQL & MinIO -> Xóa sạch toàn bộ DB & Bucket -> Restore -> Verify metadata, SHA-256, PDF download & Audit log
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class BackupRestoreDrillIntegrationTest {

    private static final String BUCKET = "phase8d-drill-bucket";

    @org.testcontainers.junit.jupiter.Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_drill_db")
            .withUsername("test")
            .withPassword("test");

    @org.testcontainers.junit.jupiter.Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("cgr.dev/chainguard/minio:latest")
            .withCommand("server", "/data")
            .withEnv("MINIO_ROOT_USER", "minioadmin")
            .withEnv("MINIO_ROOT_PASSWORD", "minioadmin")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    @org.testcontainers.junit.jupiter.Container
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
    @Autowired DocumentApprovalService approvalService;
    @Autowired DocumentDownloadService downloadService;
    @Autowired DocxGenerationWorker docxWorker;
    @Autowired PdfConversionWorker pdfWorker;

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
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void fullBackupWipeAndRestoreDrillVerifiesMetadataSha256PdfAndAuditLog() throws Exception {
        // 1. Tạo dữ liệu nghiệp vụ đầy đủ: Template -> Generate -> DOCX -> PDF -> Approve -> Release
        authenticate("sub-admin", "admin_drill", "ROLE_ADMIN", "ROLE_MAKER");
        Map<String, Object> config = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customerName", "creditLimit")),
                "formattingConfig", Map.of("creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd")));
        TemplateArtifactSummaryResponse draft = templateManagementService.uploadTemplate(
                "MARGIN_CONTRACT", "Drill Template", null, true, "DECLARATIVE_V1", config, createSampleDocx(), "drill.docx");
        templateManagementService.publishTemplate(draft.getId());

        GenerateDocumentResponse gen = generationService.submitGenerationRequest(
                GenerateDocumentRequest.builder()
                        .documentTypeCode("MARGIN_CONTRACT")
                        .businessRefId("DRILL-2026-001")
                        .ownerUserId("sub-cust-drill")
                        .payload(Map.of("customerName", "Nguyễn Văn Restore Drill", "creditLimit", 900_000_000L))
                        .build(),
                "idem-drill-001");
        String docId = gen.getDocumentId();

        ConversionJob docxJob = jobRepository.findAll().stream().filter(j -> j.getJobType() == JobType.DOCX_GEN).findFirst().orElseThrow();
        docxWorker.processDocxJob(docxJob.getId());
        ConversionJob pdfJob = jobRepository.findAll().stream().filter(j -> j.getJobType() == JobType.PDF_CONVERT).findFirst().orElseThrow();
        pdfWorker.processPdfJob(pdfJob.getId());

        authenticate("sub-checker", "checker_drill", "ROLE_CHECKER");
        approvalService.approve(docId, "Duyệt trước backup");
        approvalService.release(docId);

        GeneratedDocument beforeBackup = documentRepository.findById(docId).orElseThrow();
        assertEquals(ProcessingStatus.COMPLETED, beforeBackup.getProcessingStatus());
        long auditCountBefore = auditLogRepository.count();
        assertTrue(auditCountBefore >= 2);

        // 2. BACKUP THẬT: mysqldump bên trong container MySQL 8.4 + export toàn bộ objects từ MinIO bucket
        Container.ExecResult dumpRes = MYSQL.execInContainer(
                "sh", "-c", "MYSQL_PWD=test mysqldump --single-transaction --no-tablespaces -u test business_drill_db > /tmp/backup.sql");
        assertEquals(0, dumpRes.getExitCode(), "mysqldump thất bại: " + dumpRes.getStderr());

        Map<String, byte[]> minioBackup = new LinkedHashMap<>();
        ListObjectsV2Response listResp = s3Client.listObjectsV2(ListObjectsV2Request.builder().bucket(BUCKET).build());
        for (S3Object obj : listResp.contents()) {
            byte[] data = s3Client.getObjectAsBytes(GetObjectRequest.builder().bucket(BUCKET).key(obj.key()).build()).asByteArray();
            minioBackup.put(obj.key(), data);
        }
        assertTrue(minioBackup.size() >= 3, "Phải backup đủ Template + DOCX + PDF");

        // 3. GIẢ LẬP THẢM HỌA (WIPE SẠCH DB & BUCKET)
        auditLogRepository.deleteAll();
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();
        for (String key : minioBackup.keySet()) {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(BUCKET).key(key).build());
        }
        assertEquals(0, documentRepository.count());
        assertTrue(s3Client.listObjectsV2(ListObjectsV2Request.builder().bucket(BUCKET).build()).contents().isEmpty());

        // 4. RESTORE THẬT & ĐO RTO THỰC TẾ
        long restoreStart = System.nanoTime();
        Container.ExecResult restoreRes = MYSQL.execInContainer(
                "sh", "-c", "MYSQL_PWD=test mysql -u test business_drill_db < /tmp/backup.sql");
        assertEquals(0, restoreRes.getExitCode(), "mysql restore thất bại: " + restoreRes.getStderr());

        for (Map.Entry<String, byte[]> e : minioBackup.entrySet()) {
            s3Client.putObject(PutObjectRequest.builder().bucket(BUCKET).key(e.getKey()).build(), RequestBody.fromBytes(e.getValue()));
        }
        long restoreDurationMs = (System.nanoTime() - restoreStart) / 1_000_000L;

        // 5. XÁC MINH TOÀN VẸN SAU RESTORE: metadata, SHA-256, Presigned PDF download, phân quyền Owner & Audit log
        GeneratedDocument restoredDoc = documentRepository.findById(docId).orElseThrow();
        assertEquals(beforeBackup.getSnapshotSha256(), restoredDoc.getSnapshotSha256());
        assertEquals(beforeBackup.getPdfChecksumSha256(), restoredDoc.getPdfChecksumSha256());
        assertEquals(auditCountBefore, auditLogRepository.count());

        authenticate("sub-cust-drill", "cust_drill", "ROLE_CUSTOMER");
        DocumentDownloadResponse dl = downloadService.getDownloadUrl(docId, ArtifactType.PDF);
        HttpResponse<byte[]> pdfHttp = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(dl.getPresignedUrl())).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, pdfHttp.statusCode());
        assertEquals(beforeBackup.getPdfChecksumSha256(), S3DocumentStorageAdapter.sha256Hex(pdfHttp.body()));

        try (PDDocument pd = Loader.loadPDF(pdfHttp.body())) {
            String text = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertTrue(text.contains("Nguyễn Văn Restore Drill"));
            assertTrue(text.contains("900.000.000 VNĐ"));
        }

        Path rtoOut = Path.of("target", "phase8d-restore-drill-rto.txt");
        Files.createDirectories(rtoOut.getParent());
        Files.writeString(rtoOut, "RestoreDrillRTO_ms=" + restoreDurationMs + ", RestoredObjects=" + minioBackup.size()
                + ", RestoredAuditLogs=" + auditCountBefore + "\n", StandardCharsets.UTF_8);
    }

    private byte[] createSampleDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("HỢP ĐỒNG RESTORE DRILL — {{document_no}}");
            doc.createParagraph().createRun().setText("Khách hàng: {{customerName}} | Hạn mức: {{credit_limit_vnd}}");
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
