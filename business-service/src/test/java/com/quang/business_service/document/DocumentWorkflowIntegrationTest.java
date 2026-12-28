package com.quang.business_service.document;

import com.quang.business_service.client.IdentityUserClient;
import com.quang.business_service.client.IdentityUserSnapshot;
import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.DocumentDownloadResponse;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.DocumentAuditLog;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.PdfConverterPort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.repository.*;
import com.quang.business_service.document.service.DocumentApprovalService;
import com.quang.business_service.document.service.DocumentDownloadService;
import com.quang.business_service.document.service.DocumentGenerationService;
import com.quang.business_service.document.service.TemplateManagementService;
import com.quang.business_service.document.worker.DocumentRecoveryScheduler;
import com.quang.business_service.document.worker.DocxGenerationWorker;
import com.quang.business_service.document.worker.PdfConversionWorker;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

// Spring Boot Integration Test chạy thật trên MySQL 8.4 (Testcontainers) + Liquibase (001->002->003) + Hibernate validate + Đa luồng thật
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class DocumentWorkflowIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_test_db")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void registerMySqlProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired TemplateManagementService templateManagementService;
    @Autowired DocumentGenerationService generationService;
    @Autowired DocumentApprovalService approvalService;
    @Autowired DocumentDownloadService downloadService;
    @Autowired DocxGenerationWorker docxWorker;
    @Autowired PdfConversionWorker pdfWorker;
    @Autowired DocumentRecoveryScheduler recoveryScheduler;
    @Autowired TransactionTemplate transactionTemplate;

    @Autowired DocumentTemplateRepository templateRepository;
    @Autowired GeneratedDocumentRepository documentRepository;
    @Autowired ConversionJobRepository jobRepository;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired DocumentAuditLogRepository auditLogRepository;

    @MockitoBean DocumentStoragePort storagePort;
    @MockitoBean PdfConverterPort pdfConverterPort;
    @MockitoBean IdentityUserClient identityUserClient;
    @MockitoBean KafkaTemplate<String, Object> kafkaTemplate;
    @MockitoBean JwtDecoder jwtDecoder;

    private final Map<String, byte[]> inMemoryS3 = new ConcurrentHashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        inMemoryS3.clear();
        auditLogRepository.deleteAll();
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();

        when(storagePort.getBucketName()).thenReturn("test-bank-bucket");
        when(storagePort.putBytes(anyString(), any(byte[].class), anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            byte[] bytes = inv.getArgument(1);
            String ct = inv.getArgument(2);
            inMemoryS3.put(key, bytes);
            return StoredObjectInfo.builder()
                    .bucket("test-bank-bucket")
                    .objectKey(key)
                    .sizeBytes(bytes.length)
                    .checksumSha256(S3DocumentStorageAdapter.sha256Hex(bytes))
                    .contentType(ct)
                    .build();
        });
        when(storagePort.getBytes(anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            byte[] data = inMemoryS3.get(key);
            if (data == null) throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
            return data;
        });
        when(storagePort.generatePresignedDownloadUrl(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(inv -> URI.create("https://s3.test.local/" + inv.getArgument(0)).toURL());
        when(pdfConverterPort.engineVersion()).thenReturn("gotenberg-test:8");
        when(identityUserClient.resolveUserForContract(anyString())).thenAnswer(inv -> {
            String userId = inv.getArgument(0);
            IdentityUserSnapshot snap = new IdentityUserSnapshot();
            snap.setId(userId);
            snap.setKeycloakId(userId);
            snap.setName(userId + "@bank.local");
            snap.setFirstName("Van A");
            snap.setLastName("Nguyen");
            return snap;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void endToEndFlowTemplateToGenerateDocxPdfApprovalReleaseAndDownload() throws Exception {
        byte[] validPdf = createValidPdf();
        when(pdfConverterPort.convertDocxToPdf(any(byte[].class), anyString())).thenReturn(validPdf);

        // 1. Admin upload & publish template
        setJwt("sub-admin", "admin", "ROLE_ADMIN");
        TemplateArtifactSummaryResponse draft = templateManagementService.uploadTemplate(
                "SECURITIES_CONTRACT", "Hop dong chung khoan v1", "Mau chuan", true, "DECLARATIVE_V1",
                minimalDeclarativeConfig(),
                createSampleDocx("HOP DONG {{document_no}} - {{customer_name}}"),
                "securities-v1.docx");
        templateManagementService.publishTemplate(draft.getId());

        // 2. Maker gửi yêu cầu sinh tài liệu
        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse submitted = generationService.submitGenerationRequest(
                sampleLoanRequest("LOAN-E2E-1", "sub-cust-1"), "idem-e2e-1");
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, submitted.getBusinessStatus());
        assertEquals(ProcessingStatus.QUEUED, submitted.getProcessingStatus());

        // 3. DOCX Worker xử lý job từ DB thật
        ConversionJob docxJob = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(submitted.getDocumentId(), JobType.DOCX_GEN).orElseThrow();
        docxWorker.processDocxJob(docxJob.getId());

        GeneratedDocument afterDocx = documentRepository.findById(submitted.getDocumentId()).orElseThrow();
        assertEquals(ProcessingStatus.DOCX_STORED, afterDocx.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, afterDocx.getBusinessStatus());
        assertNotNull(afterDocx.getDocxS3Key());
        assertNotNull(afterDocx.getSnapshotSha256());

        // 4. PDF Worker xử lý job từ DB thật
        ConversionJob pdfJob = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(submitted.getDocumentId(), JobType.PDF_CONVERT).orElseThrow();
        pdfWorker.processPdfJob(pdfJob.getId());

        GeneratedDocument afterPdf = documentRepository.findById(submitted.getDocumentId()).orElseThrow();
        assertEquals(ProcessingStatus.COMPLETED, afterPdf.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.READY_FOR_APPROVAL, afterPdf.getBusinessStatus());
        assertEquals(1, afterPdf.getPdfPageCount());

        // 5. Maker không thể tự approve
        assertEquals(ErrorCode.DOC_APPROVAL_SELF_FORBIDDEN,
                assertThrows(Appexception.class, () -> approvalService.approve(submitted.getDocumentId(), "self")).getErrorCode());

        // 6. Checker approve & release
        setJwt("sub-checker", "checker_hoa", "ROLE_CHECKER");
        approvalService.approve(submitted.getDocumentId(), "OK");
        approvalService.release(submitted.getDocumentId());

        // 7. Customer đúng owner tải được; customer khác bị chặn
        setJwt("sub-cust-2", "other_cust", "ROLE_CUSTOMER");
        assertEquals(ErrorCode.UNAUTHORIZED,
                assertThrows(Appexception.class, () -> downloadService.getDownloadUrl(submitted.getDocumentId(), ArtifactType.PDF)).getErrorCode());

        setJwt("sub-cust-1", "cust_1", "ROLE_CUSTOMER");
        DocumentDownloadResponse dl = downloadService.getDownloadUrl(submitted.getDocumentId(), ArtifactType.PDF);
        assertTrue(dl.getPresignedUrl().contains(".pdf"));
        assertEquals(1, dl.getPageCount());

        List<DocumentAuditLog> logs = auditLogRepository.findAll();
        assertEquals(3, logs.size());
        assertTrue(logs.stream().anyMatch(l -> "DOCUMENT_APPROVED".equals(l.getAction())));
        assertTrue(logs.stream().anyMatch(l -> "DOCUMENT_RELEASED".equals(l.getAction())));
        assertTrue(logs.stream().anyMatch(l -> "DOCUMENT_DOWNLOADED".equals(l.getAction())));
    }

    @Test
    void concurrentIdempotentRequestsCreateSingleDocumentAndSingleJob() throws Exception {
        publishLoanTemplate(true);
        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
                ready.countDown();
                start.await();
                try {
                    return generationService.submitGenerationRequest(
                            sampleLoanRequest("LOAN-CONC-1", "sub-cust-1"), "idem-conc-1").getDocumentId();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        Set<String> docIds = new HashSet<>();
        for (Future<String> f : futures) {
            docIds.add(f.get(10, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertEquals(1, docIds.size());
        assertEquals(1, documentRepository.count());
        assertEquals(1, jobRepository.count());
        assertEquals(1, outboxEventRepository.count());
    }

    @Test
    void concurrentJobClaimingAllowsExactlyOneWorkerAndIncrementsFencingToken() throws Exception {
        publishLoanTemplate(true);
        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse doc = generationService.submitGenerationRequest(
                sampleLoanRequest("LOAN-CLAIM-1", "sub-cust-1"), "idem-claim-1");
        ConversionJob job = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(doc.getDocumentId(), JobType.DOCX_GEN).orElseThrow();

        int threads = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger claimedCount = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int workerIdx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    LocalDateTime now = LocalDateTime.now();
                    int updated = jobRepository.tryClaimJob(
                            job.getId(), JobType.DOCX_GEN, "worker-" + workerIdx, now.plusSeconds(120), now);
                    if (updated == 1) claimedCount.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> f : futures) f.get(10, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(1, claimedCount.get());
        ConversionJob reloaded = jobRepository.findById(job.getId()).orElseThrow();
        assertEquals(1L, reloaded.getFencingToken());
        assertEquals(JobStatus.RUNNING, reloaded.getStatus());
    }

    @Test
    void leaseExpirationAllowsWorkerBToClaimAndBlocksStaleWorkerAWithFencingToken() throws Exception {
        publishLoanTemplate(true);
        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse doc = generationService.submitGenerationRequest(
                sampleLoanRequest("LOAN-LEASE-1", "sub-cust-1"), "idem-lease-1");
        ConversionJob job = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(doc.getDocumentId(), JobType.DOCX_GEN).orElseThrow();

        // Worker A claim với lease đã hết hạn
        LocalDateTime now = LocalDateTime.now();
        assertEquals(1, jobRepository.tryClaimJob(job.getId(), JobType.DOCX_GEN, "worker-A", now.minusSeconds(10), now));
        long tokenA = jobRepository.findById(job.getId()).orElseThrow().getFencingToken();
        assertEquals(1L, tokenA);

        // Worker B chiếm lại job sau khi lease hết hạn -> tokenB = 2
        assertEquals(1, jobRepository.tryClaimJob(job.getId(), JobType.DOCX_GEN, "worker-B", now.plusSeconds(120), now));
        long tokenB = jobRepository.findById(job.getId()).orElseThrow().getFencingToken();
        assertEquals(2L, tokenB);

        // Worker A cố chốt kết quả bằng token cũ -> bị từ chối (0 dòng)
        assertEquals(0, jobRepository.completeJobIfFencingTokenMatches(job.getId(), tokenA, now));
        // Worker B chốt kết quả bằng token mới -> thành công (1 dòng)
        assertEquals(1, jobRepository.completeJobIfFencingTokenMatches(job.getId(), tokenB, now));
        assertEquals(JobStatus.SUCCEEDED, jobRepository.findById(job.getId()).orElseThrow().getStatus());
    }

    @Test
    void concurrentSnapshotFreezePreventsOverwriteByOtherWorkers() throws Exception {
        publishLoanTemplate(true);
        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse doc = generationService.submitGenerationRequest(
                sampleLoanRequest("LOAN-SNAP-1", "sub-cust-1"), "idem-snap-1");

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger freezeWins = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    int updated = documentRepository.freezeSnapshotIfAbsent(
                            doc.getDocumentId(),
                            Map.of("fields", Map.of("winner", "worker-" + idx), "tables", Map.of()),
                            "sha-worker-" + idx);
                    if (updated == 1) freezeWins.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> f : futures) f.get(10, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(1, freezeWins.get());
        GeneratedDocument persisted = documentRepository.findById(doc.getDocumentId()).orElseThrow();
        assertNotNull(persisted.getSnapshotSha256());
        assertTrue(persisted.getSnapshotSha256().startsWith("sha-worker-"));
    }

    @Test
    void workerCrashRecoveryRequeuesExpiredJobAndDuplicateKafkaEventIsIgnored() throws Exception {
        publishLoanTemplate(true);
        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse doc = generationService.submitGenerationRequest(
                sampleLoanRequest("LOAN-REC-1", "sub-cust-1"), "idem-rec-1");
        ConversionJob job = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(doc.getDocumentId(), JobType.DOCX_GEN).orElseThrow();

        // Giả lập worker crash khi đang RUNNING và hết hạn lease
        job.setStatus(JobStatus.RUNNING);
        job.setLeaseOwner("dead-worker");
        job.setLeaseUntil(LocalDateTime.now().minusMinutes(5));
        job.setAttemptCount(1);
        jobRepository.save(job);

        long outboxBefore = outboxEventRepository.count();
        recoveryScheduler.recoverStuckAndDueRetryJobs();

        ConversionJob recovered = jobRepository.findById(job.getId()).orElseThrow();
        assertEquals(JobStatus.QUEUED, recovered.getStatus());
        assertNull(recovered.getLeaseOwner());
        assertEquals(outboxBefore + 1, outboxEventRepository.count());

        // Chạy DOCX worker lần 1 -> thành công, gửi trùng event Kafka lần 2 -> bỏ qua
        docxWorker.onDocxGenerationEvent(Map.of("jobId", job.getId()));
        long pdfJobsAfterFirst = jobRepository.findByDocumentIdAndJobTypeAndStatusIn(
                doc.getDocumentId(), JobType.PDF_CONVERT, List.of(JobStatus.QUEUED)).size();
        assertEquals(1, pdfJobsAfterFirst);

        docxWorker.onDocxGenerationEvent(Map.of("jobId", job.getId()));
        long pdfJobsAfterDup = jobRepository.findByDocumentIdAndJobTypeAndStatusIn(
                doc.getDocumentId(), JobType.PDF_CONVERT, List.of(JobStatus.QUEUED)).size();
        assertEquals(1, pdfJobsAfterDup);
    }

    @Test
    void gotenbergTimeoutRetriesAndAutoApprovedRecordsSystemAuditInDb() throws Exception {
        byte[] validPdf = createValidPdf();
        when(pdfConverterPort.convertDocxToPdf(any(byte[].class), anyString()))
                .thenThrow(new Appexception(ErrorCode.DOC_PDF_CONVERSION_FAILED))
                .thenReturn(validPdf);

        publishLoanTemplate(false); // requiresApproval = false -> AUTO_APPROVED
        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse doc = generationService.submitGenerationRequest(
                sampleLoanRequest("LOAN-AUTO-IT", "sub-cust-1"), "idem-auto-it");

        ConversionJob docxJob = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(doc.getDocumentId(), JobType.DOCX_GEN).orElseThrow();
        docxWorker.processDocxJob(docxJob.getId());

        ConversionJob pdfJob = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(doc.getDocumentId(), JobType.PDF_CONVERT).orElseThrow();
        // Lần 1: Gotenberg timeout -> RETRY_WAIT (TRANSIENT), DOCX nguyên vẹn
        pdfWorker.processPdfJob(pdfJob.getId());
        ConversionJob failedPdfJob = jobRepository.findById(pdfJob.getId()).orElseThrow();
        assertEquals(JobStatus.RETRY_WAIT, failedPdfJob.getStatus());
        assertEquals(ErrorCategory.TRANSIENT, failedPdfJob.getErrorCategory());
        assertEquals(ProcessingStatus.FAILED_CONVERSION, failedPdfJob.getFailedStage());

        // Đưa về QUEUED và retry lần 2 -> thành công + AUTO_APPROVED + ghi audit SYSTEM
        failedPdfJob.setStatus(JobStatus.QUEUED);
        failedPdfJob.setNextRetryAt(LocalDateTime.now().minusSeconds(1));
        jobRepository.save(failedPdfJob);

        pdfWorker.processPdfJob(pdfJob.getId());
        GeneratedDocument finalDoc = documentRepository.findById(doc.getDocumentId()).orElseThrow();
        assertEquals(ProcessingStatus.COMPLETED, finalDoc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.APPROVED, finalDoc.getBusinessStatus());
        assertEquals("SYSTEM", finalDoc.getApprovedById());
        assertEquals("AUTO_APPROVED", finalDoc.getApprovalComment());

        List<DocumentAuditLog> logs = auditLogRepository.findAll();
        assertTrue(logs.stream().anyMatch(l ->
                "DOCUMENT_AUTO_APPROVED".equals(l.getAction()) && "SYSTEM".equals(l.getActorId())));
    }

    @Test
    void databaseTransactionRollbackLeavesNoPartialRecords() {
        assertThrows(RuntimeException.class, () -> transactionTemplate.executeWithoutResult(status -> {
            outboxEventRepository.save(OutboxEvent.builder()
                    .aggregateType("DOCUMENT")
                    .aggregateId("rollback-doc")
                    .topic("test-topic")
                    .eventKey("rollback-doc")
                    .payload(Map.of("k", "v"))
                    .status(OutboxStatus.PENDING)
                    .nextRetryAt(LocalDateTime.now())
                    .build());
            throw new RuntimeException("Simulated DB rollback");
        }));
        assertEquals(0, outboxEventRepository.count());
    }

    @Test
    void newMarginContractTypeRunsEndToEndWithZeroJavaResolverOrRule() throws Exception {
        byte[] validPdf = createValidPdf();
        when(pdfConverterPort.convertDocxToPdf(any(byte[].class), anyString())).thenReturn(validPdf);

        // Cấu hình hoàn toàn bằng JSON cho loại hợp đồng MỚI: MARGIN_CONTRACT (không có class Java Resolver/Rule riêng)
        Map<String, Object> marginRuleConfig = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of(
                        "requiredFields", List.of("account.holderName", "creditLimit", "effectiveDate"),
                        "fieldTypes", Map.of("creditLimit", "NUMBER", "effectiveDate", "DATE", "securities", "ARRAY")),
                "fieldMappings", Map.of("holder_name", "account.holderName"),
                "formattingConfig", Map.of(
                        "creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd", "wordsField", "credit_limit_words"),
                        "effectiveDate", Map.of("type", "DATE", "targetField", "effective_date_vn")),
                "tableKeys", List.of("securities"),
                "clauses", Map.of("VIP_MARGIN", "Khách hàng VIP được hưởng lãi suất ký quỹ ưu đãi 9.5%/năm."),
                "rules", List.of(
                        Map.of(
                                "id", "R_MARGIN_VIP",
                                "priority", 100,
                                "effectiveFrom", "2026-01-01",
                                "effectiveTo", "2026-12-31",
                                "condition", Map.of("op", "EQ", "field", "customerTier", "value", "VIP"),
                                "enableSections", List.of("VIP_MARGIN_SECTION"),
                                "enableClauses", List.of("VIP_MARGIN"),
                                "setVariables", Map.of("is_vip", true))));

        setJwt("sub-admin", "admin", "ROLE_ADMIN");
        TemplateArtifactSummaryResponse draft = templateManagementService.uploadTemplate(
                "MARGIN_CONTRACT", "Hợp đồng Giao dịch Ký quỹ", "Config-driven", true,
                "DECLARATIVE_V1", marginRuleConfig,
                createSampleDocx("HĐ KÝ QUỸ {{document_no}} - {{holder_name}} - {{credit_limit_vnd}} ({{credit_limit_words}}) {{?has_clause_vip_margin}}{{clause_vip_margin}}{{/has_clause_vip_margin}}"),
                "margin-v1.docx");
        templateManagementService.publishTemplate(draft.getId());

        setJwt("sub-maker", "maker_quang", "ROLE_MAKER");
        GenerateDocumentResponse submitted = generationService.submitGenerationRequest(
                GenerateDocumentRequest.builder()
                        .documentTypeCode("MARGIN_CONTRACT")
                        .businessRefId("MRG-2026-01")
                        .ownerUserId("sub-cust-1")
                        .payload(Map.of(
                                "customerTier", "VIP",
                                "creditLimit", 2000000000L,
                                "effectiveDate", "2026-12-21",
                                "account", Map.of("holderName", "Trịnh Văn Quang"),
                                "securities", List.of(Map.of("symbol", "VNM", "ratio", "50%"))))
                        .build(),
                "idem-margin-1");

        ConversionJob docxJob = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(submitted.getDocumentId(), JobType.DOCX_GEN).orElseThrow();
        docxWorker.processDocxJob(docxJob.getId());

        ConversionJob pdfJob = jobRepository.findTopByDocumentIdAndJobTypeOrderByIdDesc(submitted.getDocumentId(), JobType.PDF_CONVERT).orElseThrow();
        pdfWorker.processPdfJob(pdfJob.getId());

        GeneratedDocument finalDoc = documentRepository.findById(submitted.getDocumentId()).orElseThrow();
        assertEquals(ProcessingStatus.COMPLETED, finalDoc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.READY_FOR_APPROVAL, finalDoc.getBusinessStatus());
        assertNotNull(finalDoc.getDocxS3Key());
        assertNotNull(finalDoc.getPdfS3Key());
    }

    private void publishLoanTemplate(boolean requiresApproval) throws Exception {
        setJwt("sub-admin", "admin", "ROLE_ADMIN");
        TemplateArtifactSummaryResponse draft = templateManagementService.uploadTemplate(
                "SECURITIES_CONTRACT", "Hop dong chung khoan", null, requiresApproval, "DECLARATIVE_V1",
                minimalDeclarativeConfig(),
                createSampleDocx("HOP DONG {{document_no}} - {{customer_name}}"), "securities.docx");
        templateManagementService.publishTemplate(draft.getId());
        SecurityContextHolder.clearContext();
    }

    private Map<String, Object> minimalDeclarativeConfig() {
        return Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customerName")),
                "fieldMappings", Map.of("customer_name", "customerName"),
                "rules", List.of());
    }

    private GenerateDocumentRequest sampleLoanRequest(String refId, String ownerId) {
        return GenerateDocumentRequest.builder()
                .documentTypeCode("SECURITIES_CONTRACT")
                .businessRefId(refId)
                .ownerUserId(ownerId)
                .payload(Map.of(
                        "customerName", "Nguyen Van A",
                        "amount", 1500000000))
                .build();
    }

    private byte[] createSampleDocx(String text) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(text);
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private byte[] createValidPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(bos);
            return bos.toByteArray();
        }
    }

    private void setJwt(String sub, String username, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "RS256").subject(sub)
                .claim("preferred_username", username).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        List<SimpleGrantedAuthority> authorities = Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities, username));
    }
}
