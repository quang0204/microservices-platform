package com.quang.business_service.document;

import com.quang.business_service.client.IdentityUserClient;
import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.engine.PdfValidator;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.repository.*;
import com.quang.business_service.document.service.DocumentGenerationService;
import com.quang.business_service.document.service.TemplateManagementService;
import com.quang.business_service.document.worker.DocxGenerationWorker;
import com.quang.business_service.document.worker.PdfConversionWorker;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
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

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

// Phase 5 Integration & Reliability Tests trên MySQL 8.4 thật + Gotenberg 8 thật:
// - Logo trong header + chữ ký + con dấu trong body -> DOCX & PDF thực tế
// - S3 timeout -> RETRY_WAIT (TRANSIENT) -> retry thành công cùng checksum
// - Asset bị ghi đè trên S3 sau lần 1 -> DOC_CHECKSUM_MISMATCH (DEAD_LETTER), không dùng ảnh mới
// - Stale worker mất lease bị fencingToken chặn ghi đè artifact của attempt mới
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class DynamicImageAssetIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_phase5_db")
            .withUsername("test")
            .withPassword("test");

    @Container
    static final GenericContainer<?> GOTENBERG = new GenericContainer<>("gotenberg/gotenberg:8")
            .withExposedPorts(3000)
            .waitingFor(Wait.forHttp("/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(60)));

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("gotenberg.base-url", () -> "http://" + GOTENBERG.getHost() + ":" + GOTENBERG.getMappedPort(3000));
    }

    @Autowired TemplateManagementService templateManagementService;
    @Autowired DocumentGenerationService generationService;
    @Autowired DocxGenerationWorker docxWorker;
    @Autowired PdfConversionWorker pdfWorker;
    @Autowired DocumentTemplateRepository templateRepository;
    @Autowired GeneratedDocumentRepository documentRepository;
    @Autowired ConversionJobRepository jobRepository;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired DocumentAuditLogRepository auditLogRepository;

    @MockitoBean DocumentStoragePort storagePort;
    @MockitoBean IdentityUserClient identityUserClient;
    @MockitoBean KafkaTemplate<String, Object> kafkaTemplate;
    @MockitoBean JwtDecoder jwtDecoder;

    private final Map<String, byte[]> inMemoryS3 = new ConcurrentHashMap<>();
    private final PdfValidator pdfValidator = new PdfValidator();
    private byte[] logoPng;
    private byte[] signaturePng;
    private byte[] sealJpg;

    @BeforeEach
    void setUp() throws Exception {
        inMemoryS3.clear();
        auditLogRepository.deleteAll();
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();

        logoPng = createSampleImage(240, 80, "png", new Color(15, 76, 129), "LPS BANK");
        signaturePng = createSampleImage(300, 100, "png", new Color(25, 25, 112), "Chu ky KH");
        sealJpg = createSampleImage(180, 180, "jpg", new Color(180, 20, 20), "DAU DO");

        inMemoryS3.put("assets/logo/lps-bank-v1.png", logoPng);
        inMemoryS3.put("assets/signature/cust_01/sig-2026-v1.png", signaturePng);
        inMemoryS3.put("assets/seal/lps-seal-v1.jpg", sealJpg);

        when(storagePort.getBucketName()).thenReturn("test-bank-bucket");
        when(storagePort.exists(anyString())).thenAnswer(inv -> inMemoryS3.containsKey(inv.getArgument(0)));
        when(storagePort.putBytes(anyString(), any(byte[].class), anyString())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            byte[] bytes = inv.getArgument(1);
            String ct = inv.getArgument(2);
            inMemoryS3.put(key, bytes);
            return StoredObjectInfo.builder()
                    .bucket("test-bank-bucket").objectKey(key)
                    .checksumSha256(S3DocumentStorageAdapter.sha256Hex(bytes))
                    .sizeBytes(bytes.length).contentType(ct).build();
        });
        when(storagePort.getBytes(anyString())).thenAnswer(inv -> {
            byte[] data = inMemoryS3.get(inv.getArgument(0));
            if (data == null) throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
            return data;
        });

        authenticate("sub-admin", "admin", "ROLE_ADMIN", "ROLE_MAKER");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void workerResolvesLogoSignatureAndSealIntoDocxAndGotenberg8Pdf() throws Exception {
        uploadAndPublishMultiImageTemplate();

        GenerateDocumentResponse resp = generationService.submitGenerationRequest(
                GenerateDocumentRequest.builder()
                        .documentTypeCode("MARGIN_CONTRACT")
                        .businessRefId("MRG-IMG-001")
                        .ownerUserId("cust_01")
                        .payload(Map.of(
                                "customerName", "Trịnh Văn Quang",
                                "creditLimit", 2_000_000_000L,
                                "signatureAssetId", "sig-2026-v1"))
                        .build(),
                "idem-img-001");

        runDocxAndPdfWorkers(resp.getDocumentId());

        GeneratedDocument doc = documentRepository.findById(resp.getDocumentId()).orElseThrow();
        assertEquals(ProcessingStatus.COMPLETED, doc.getProcessingStatus());
        assertNotNull(doc.getDocxS3Key());
        assertNotNull(doc.getPdfS3Key());

        // 1. Xác minh snapshot lưu metadata + SHA-256 cho cả 3 ảnh (KHÔNG lưu binary vào MySQL)
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> assetsSnap = (Map<String, Map<String, Object>>) doc.getSnapshotPayload().get("assets");
        assertNotNull(assetsSnap);
        assertEquals(3, assetsSnap.size());
        assertEquals(S3DocumentStorageAdapter.sha256Hex(logoPng), assetsSnap.get("logo").get("checksumSha256"));
        assertEquals(S3DocumentStorageAdapter.sha256Hex(signaturePng), assetsSnap.get("signature").get("checksumSha256"));
        assertEquals(S3DocumentStorageAdapter.sha256Hex(sealJpg), assetsSnap.get("companySeal").get("checksumSha256"));
        assertFalse(assetsSnap.get("logo").containsKey("bytes"));

        // 2. Xác minh file DOCX chứa ảnh logo trong Header và 2 ảnh chữ ký + con dấu trong Body
        byte[] docxBytes = inMemoryS3.get(doc.getDocxS3Key());
        try (XWPFDocument outDoc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            boolean hasHeaderLogo = outDoc.getHeaderList().stream().anyMatch(h -> !h.getAllPictures().isEmpty());
            assertTrue(hasHeaderLogo, "Header DOCX phải chứa ảnh logo");
            assertTrue(outDoc.getAllPictures().size() >= 2, "Body DOCX phải chứa chữ ký và con dấu");
        }

        // 3. Xác minh PDF thật từ Gotenberg 8
        byte[] pdfBytes = inMemoryS3.get(doc.getPdfS3Key());
        assertTrue(pdfValidator.validateAndCountPages(pdfBytes) >= 1);
        try (PDDocument pdDoc = Loader.loadPDF(pdfBytes)) {
            String text = new PDFTextStripper().getText(pdDoc);
            assertTrue(text.contains("Trịnh Văn Quang"));
            assertTrue(text.contains("Hai tỷ đồng"));
            assertFalse(text.contains("{{"));

            BufferedImage pageImg = new PDFRenderer(pdDoc).renderImageWithDPI(0, 120);
            assertTrue(countNonWhitePixels(pageImg) > 1500, "Trang PDF có logo/chữ ký/con dấu không được trắng");
        }
    }

    @Test
    void s3TimeoutTriggersTransientRetryAndSucceedsWithSameAssetChecksum() throws Exception {
        uploadAndPublishMultiImageTemplate();

        AtomicInteger logoFetchAttempts = new AtomicInteger(0);
        when(storagePort.getBytes(eq("assets/logo/lps-bank-v1.png"))).thenAnswer(inv -> {
            if (logoFetchAttempts.incrementAndGet() == 1) {
                throw new Appexception(ErrorCode.DOC_STORAGE_ERROR); // Lần 1: S3 timeout
            }
            return logoPng; // Lần 2: S3 phục hồi
        });

        GenerateDocumentResponse resp = generationService.submitGenerationRequest(
                GenerateDocumentRequest.builder()
                        .documentTypeCode("MARGIN_CONTRACT")
                        .businessRefId("MRG-RETRY-001")
                        .ownerUserId("cust_01")
                        .payload(Map.of("customerName", "Nguyễn Retry", "creditLimit", 500_000_000L, "signatureAssetId", "sig-2026-v1"))
                        .build(),
                "idem-img-retry-001");

        ConversionJob docxJob = findJob(resp.getDocumentId(), JobType.DOCX_GEN);

        // Lần 1: S3 timeout -> RETRY_WAIT + TRANSIENT
        docxWorker.processDocxJob(docxJob.getId());
        ConversionJob afterFail = jobRepository.findById(docxJob.getId()).orElseThrow();
        assertEquals(JobStatus.RETRY_WAIT, afterFail.getStatus());
        assertEquals(ErrorCategory.TRANSIENT, afterFail.getErrorCategory());

        // Đẩy nextRetryAt về quá khứ để chạy retry lần 2
        afterFail.setNextRetryAt(LocalDateTime.now().minusSeconds(5));
        jobRepository.save(afterFail);

        docxWorker.processDocxJob(docxJob.getId());
        ConversionJob afterRetry = jobRepository.findById(docxJob.getId()).orElseThrow();
        assertEquals(JobStatus.SUCCEEDED, afterRetry.getStatus());

        GeneratedDocument done = documentRepository.findById(resp.getDocumentId()).orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> assetsSnap = (Map<String, Map<String, Object>>) done.getSnapshotPayload().get("assets");
        assertEquals(S3DocumentStorageAdapter.sha256Hex(logoPng), assetsSnap.get("logo").get("checksumSha256"));
    }

    @Test
    void retryDetectsMutatedAssetOnS3AndBlocksStaleWorkerWithFencingToken() throws Exception {
        uploadAndPublishMultiImageTemplate();

        GenerateDocumentResponse resp = generationService.submitGenerationRequest(
                GenerateDocumentRequest.builder()
                        .documentTypeCode("MARGIN_CONTRACT")
                        .businessRefId("MRG-MUTATE-001")
                        .ownerUserId("cust_01")
                        .payload(Map.of("customerName", "Lê Bất Biến", "creditLimit", 700_000_000L, "signatureAssetId", "sig-2026-v1"))
                        .build(),
                "idem-img-mutate-001");

        ConversionJob docxJob = findJob(resp.getDocumentId(), JobType.DOCX_GEN);
        docxWorker.processDocxJob(docxJob.getId());

        // Kiểm chứng fencingToken: stale worker với token=1 (khi job đã hoàn tất hoặc token đã tăng) không thể ghi đè
        assertEquals(0, jobRepository.completeJobIfFencingTokenMatches(docxJob.getId(), 0L, LocalDateTime.now()));

        // Mô phỏng tình huống retry sau khi snapshot đã đóng băng nhưng asset trên S3 bị thay thế bằng ảnh khác
        GeneratedDocument doc = documentRepository.findById(resp.getDocumentId()).orElseThrow();
        doc.setProcessingStatus(ProcessingStatus.FAILED_DOCX);
        documentRepository.save(doc);

        byte[] mutatedLogo = createSampleImage(240, 80, "png", Color.GREEN, "FAKE BANK");
        inMemoryS3.put("assets/logo/lps-bank-v1.png", mutatedLogo);

        ConversionJob retryJob = jobRepository.save(ConversionJob.builder()
                .documentId(doc.getId())
                .jobType(JobType.DOCX_GEN)
                .status(JobStatus.QUEUED)
                .attemptCount(1)
                .maxAttempts(5)
                .nextRetryAt(LocalDateTime.now().minusSeconds(1))
                .build());

        docxWorker.processDocxJob(retryJob.getId());

        ConversionJob failedRetry = jobRepository.findById(retryJob.getId()).orElseThrow();
        assertEquals(JobStatus.DEAD_LETTER, failedRetry.getStatus());
        assertEquals(ErrorCategory.TECHNICAL_PERMANENT_ERROR, failedRetry.getErrorCategory());
        assertEquals(ErrorCode.DOC_CHECKSUM_MISMATCH.name(), failedRetry.getLastErrorCode());
    }

    private void uploadAndPublishMultiImageTemplate() throws Exception {
        byte[] tplBytes = createMultiImageDocxTemplate();
        Map<String, Object> config = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customerName", "creditLimit")),
                "formattingConfig", Map.of(
                        "creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd", "wordsField", "credit_limit_words")),
                "imageAssets", Map.of(
                        "logo", Map.of("assetType", "LOGO", "s3Key", "assets/logo/lps-bank-v1.png", "required", true, "maxWidthPx", 120, "maxHeightPx", 40),
                        "signature", Map.of("assetType", "SIGNATURE", "sourceField", "signatureAssetId", "required", true, "maxWidthPx", 150, "maxHeightPx", 60),
                        "companySeal", Map.of("assetType", "COMPANY_SEAL", "s3Key", "assets/seal/lps-seal-v1.jpg", "required", true, "maxWidthPx", 90, "maxHeightPx", 90)));

        TemplateArtifactSummaryResponse draft = templateManagementService.uploadTemplate(
                "MARGIN_CONTRACT", "Hợp đồng có Logo + Chữ ký + Con dấu", null, false,
                "DECLARATIVE_V1", config, tplBytes, "margin-images.docx");
        templateManagementService.publishTemplate(draft.getId());
    }

    private byte[] createMultiImageDocxTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
            header.createParagraph().createRun().setText("{{@logo}}   HỢP ĐỒNG KÝ QUỸ: {{document_no}}");
            doc.createParagraph().createRun().setText("Khách hàng: {{customerName}}");
            doc.createParagraph().createRun().setText("Hạn mức: {{credit_limit_vnd}} ({{credit_limit_words}})");
            doc.createParagraph().createRun().setText("Chữ ký khách hàng: {{@signature}}");
            doc.createParagraph().createRun().setText("Con dấu ngân hàng: {{@companySeal}}");
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private byte[] createSampleImage(int w, int h, String fmt, Color bg, String label) throws Exception {
        BufferedImage img = new BufferedImage(w, h, "jpg".equals(fmt) ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(bg);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 16));
        g.drawString(label, 12, h / 2 + 6);
        g.dispose();
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            ImageIO.write(img, fmt, bos);
            return bos.toByteArray();
        }
    }

    private void runDocxAndPdfWorkers(String docId) {
        docxWorker.processDocxJob(findJob(docId, JobType.DOCX_GEN).getId());
        pdfWorker.processPdfJob(findJob(docId, JobType.PDF_CONVERT).getId());
    }

    private ConversionJob findJob(String docId, JobType type) {
        return jobRepository.findAll().stream()
                .filter(j -> j.getDocumentId().equals(docId) && j.getJobType() == type)
                .findFirst().orElseThrow();
    }

    private int countNonWhitePixels(BufferedImage img) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y += 2) {
            for (int x = 0; x < img.getWidth(); x += 2) {
                if ((img.getRGB(x, y) & 0x00FFFFFF) != 0x00FFFFFF) count++;
            }
        }
        return count;
    }

    private void authenticate(String sub, String username, String... roles) {
        Jwt jwt = Jwt.withTokenValue("mock-jwt-" + sub).header("alg", "RS256").subject(sub)
                .claim("preferred_username", username).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(600)).build();
        List<SimpleGrantedAuthority> auths = Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, auths, username));
    }
}
