package com.quang.business_service.document;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.quang.business_service.client.IdentityUserClient;
import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.document.engine.ImageAssetResolver;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.repository.*;
import com.quang.business_service.document.worker.PdfConversionWorker;
import com.quang.common.security.GatewayInternalSecretValidator;
import com.quang.common.security.SecurityConstants;
import jakarta.servlet.Filter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Phase 6 — Live Infrastructure Integration Test (KHÔNG mock S3, KHÔNG mock Kafka, KHÔNG mock Redis, KHÔNG mock Gotenberg):
// Chạy đồng thời 5 container thật: MySQL 8.4 + MinIO (S3 Versioning) + Apache Kafka 3.9.0 + Redis 7 + Gotenberg 8
// cùng full Spring SecurityFilterChain (NimbusJwtDecoder RSA-256 + KeycloakJwtAuthenticationConverter + RedisJwtSecurityFilter).
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        "spring.task.scheduling.enabled=true",
        "document.outbox.poll-delay-ms=400",
        "spring.data.redis.timeout=2s"
})
@ActiveProfiles("test")
@Import(LiveInfrastructureIntegrationTest.LiveJwtSecurityTestConfig.class)
@Testcontainers
class LiveInfrastructureIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String LIVE_BUCKET = "live-bank-bucket";
    private static final int KAFKA_PORT = findFreePort();
    private static final int REDIS_PORT = findFreePort();
    private static final int GOTENBERG_PORT = findFreePort();

    private static final KeyPair RSA_KEY_PAIR = generateRsaKeyPair();

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_phase6_db")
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
    static final GenericContainer<?> KAFKA = new GenericContainer<>("apache/kafka:3.9.0")
            .withExposedPorts(9092)
            .withCreateContainerCmdModifier(cmd -> cmd.withHostConfig(
                    HostConfig.newHostConfig().withPortBindings(
                            new PortBinding(Ports.Binding.bindPort(KAFKA_PORT), new ExposedPort(9092)))))
            .withEnv("KAFKA_NODE_ID", "1")
            .withEnv("KAFKA_PROCESS_ROLES", "broker,controller")
            .withEnv("KAFKA_LISTENERS", "PLAINTEXT://:9092,CONTROLLER://localhost:9093")
            .withEnv("KAFKA_ADVERTISED_LISTENERS", "PLAINTEXT://localhost:" + KAFKA_PORT)
            .withEnv("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER")
            .withEnv("KAFKA_INTER_BROKER_LISTENER_NAME", "PLAINTEXT")
            .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT")
            .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:9093")
            .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1")
            .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", "1")
            .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", "1")
            .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "true")
            .withEnv("CLUSTER_ID", "MkU3OEVBNTcwNTJENDM2Qk")
            .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1).withStartupTimeout(Duration.ofSeconds(60)));

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379)
            .withCreateContainerCmdModifier(cmd -> cmd.withHostConfig(
                    HostConfig.newHostConfig().withPortBindings(
                            new PortBinding(Ports.Binding.bindPort(REDIS_PORT), new ExposedPort(6379)))))
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofSeconds(30)));

    @Container
    static final GenericContainer<?> GOTENBERG = new GenericContainer<>("gotenberg/gotenberg:8")
            .withExposedPorts(3000)
            .withCreateContainerCmdModifier(cmd -> cmd.withHostConfig(
                    HostConfig.newHostConfig().withPortBindings(
                            new PortBinding(Ports.Binding.bindPort(GOTENBERG_PORT), new ExposedPort(3000)))))
            .waitingFor(Wait.forHttp("/health").forPort(3000).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    @DynamicPropertySource
    static void registerLiveInfraProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);

        registry.add("aws.region", () -> "us-east-1");
        registry.add("aws.access-key", () -> "minioadmin");
        registry.add("aws.secret-key", () -> "minioadmin");
        registry.add("aws.s3.bucket", () -> LIVE_BUCKET);
        registry.add("aws.s3.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("aws.s3.path-style-access", () -> "true");
        registry.add("aws.s3.sse-enabled", () -> "false");

        registry.add("spring.kafka.bootstrap-servers", () -> "localhost:" + KAFKA_PORT);
        registry.add("spring.data.redis.host", () -> "localhost");
        registry.add("spring.data.redis.port", () -> REDIS_PORT);
        registry.add("gotenberg.base-url", () -> "http://localhost:" + GOTENBERG_PORT);
    }

    @TestConfiguration
    static class LiveJwtSecurityTestConfig {
        @Bean
        @Primary
        JwtDecoder liveTestJwtDecoder() {
            return NimbusJwtDecoder.withPublicKey((RSAPublicKey) RSA_KEY_PAIR.getPublic()).build();
        }
    }

    @Autowired WebApplicationContext wac;
    @Autowired @Qualifier("springSecurityFilterChain") Filter springSecurityFilterChain;
    @Autowired S3Client s3Client;
    @Autowired DocumentStoragePort storagePort;
    @Autowired ImageAssetResolver imageAssetResolver;
    @Autowired StringRedisTemplate redisTemplate;
    @Autowired KafkaTemplate<String, Object> kafkaTemplate;
    @Autowired PdfConversionWorker pdfWorker;

    @Autowired DocumentTemplateRepository templateRepository;
    @Autowired GeneratedDocumentRepository documentRepository;
    @Autowired ConversionJobRepository jobRepository;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired DocumentAuditLogRepository auditLogRepository;

    @MockitoBean IdentityUserClient identityUserClient;

    private MockMvc mockMvc;
    private byte[] logoPng;
    private byte[] signaturePng;
    private byte[] sealJpg;

    @BeforeAll
    static void verifyContainersUp() {
        assertTrue(MYSQL.isRunning());
        assertTrue(MINIO.isRunning());
        assertTrue(KAFKA.isRunning());
        assertTrue(REDIS.isRunning());
        assertTrue(GOTENBERG.isRunning());
    }

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(springSecurityFilterChain)
                .build();

        // Đảm bảo bucket MinIO tồn tại và đã bật S3 Versioning
        ensureBucketWithVersioning();

        auditLogRepository.deleteAll();
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();

        logoPng = createSampleImage(240, 80, "png", new Color(15, 76, 129), "LPS BANK");
        signaturePng = createSampleImage(300, 100, "png", new Color(25, 25, 112), "Chu ky KH");
        sealJpg = createSampleImage(180, 180, "jpg", new Color(180, 20, 20), "DAU DO");
    }

    // --- 1. E2E WORKFLOW THẬT: HTTP -> Outbox -> Kafka 3.9 -> Workers -> MinIO -> Gotenberg 8 -> PDFBox -> Approval -> Presigned Download ---

    @Test
    void test1_fullEndToEndWorkflowAcrossLiveMinioKafkaGotenbergRedisAndMysql() throws Exception {
        // Upload 3 dynamic assets thật lên MinIO (có Versioning)
        StoredObjectInfo logoInfo = storagePort.putBytes("assets/logo/lps-live-v1.png", logoPng, "image/png");
        StoredObjectInfo sigInfo = storagePort.putBytes("assets/signature/sub-cust-live/sig-v1.png", signaturePng, "image/png");
        StoredObjectInfo sealInfo = storagePort.putBytes("assets/seal/lps-seal-v1.jpg", sealJpg, "image/jpeg");
        assertNotNull(logoInfo.getVersionId(), "MinIO bucket đã bật Versioning phải trả versionId");
        assertNotNull(sigInfo.getVersionId());
        assertNotNull(sealInfo.getVersionId());

        String adminJwt = signJwt("sub-admin", "admin_live", List.of("ADMIN"), 300);
        String makerJwt = signJwt("sub-maker", "maker_live", List.of("MAKER"), 300);
        String checkerJwt = signJwt("sub-checker", "checker_live", List.of("CHECKER"), 300);
        String customerJwt = signJwt("sub-cust-live", "cust_live", List.of("CUSTOMER"), 300);

        // 1. Upload + Publish template qua HTTP thật (đi qua SecurityFilterChain)
        String ruleConfigJson = MAPPER.writeValueAsString(Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customerName", "creditLimit")),
                "formattingConfig", Map.of(
                        "creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd", "wordsField", "credit_limit_words")),
                "imageAssets", Map.of(
                        "logo", Map.of("assetType", "LOGO", "s3Key", "assets/logo/lps-live-v1.png", "required", true, "maxWidthPx", 120, "maxHeightPx", 40),
                        "signature", Map.of("assetType", "SIGNATURE", "sourceField", "signatureAssetId", "required", true, "maxWidthPx", 150, "maxHeightPx", 60),
                        "companySeal", Map.of("assetType", "COMPANY_SEAL", "s3Key", "assets/seal/lps-seal-v1.jpg", "required", true, "maxWidthPx", 90, "maxHeightPx", 90))));

        MockMultipartFile docxPart = new MockMultipartFile("file", "live-contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", createMultiImageTemplate());

        MvcResult uploadRes = mockMvc.perform(multipart("/api/v1/documents/templates")
                        .file(docxPart)
                        .header("Authorization", "Bearer " + adminJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString())
                        .param("docTypeCode", "MARGIN_CONTRACT")
                        .param("name", "Hợp đồng Ký quỹ Live E2E")
                        .param("requiresApproval", "true")
                        .param("ruleKey", "DECLARATIVE_V1")
                        .param("ruleConfigJson", ruleConfigJson))
                .andExpect(status().isCreated())
                .andReturn();
        Long templateId = MAPPER.readTree(uploadRes.getResponse().getContentAsString()).path("result").path("id").asLong();

        mockMvc.perform(post("/api/v1/documents/templates/" + templateId + "/publish")
                        .header("Authorization", "Bearer " + adminJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.status").value("PUBLISHED"));

        // 2. Maker gửi yêu cầu Generate -> OutboxRelayScheduler tự đẩy Kafka 3.9 -> Workers tự consume -> MinIO + Gotenberg 8
        Map<String, Object> genBody = Map.of(
                "documentTypeCode", "MARGIN_CONTRACT",
                "businessRefId", "LIVE-E2E-001",
                "ownerUserId", "sub-cust-live",
                "payload", Map.of(
                        "customerName", "Trịnh Văn Quang Live",
                        "creditLimit", 2_500_000_000L,
                        "signatureAssetId", "sig-v1"));

        MvcResult genRes = mockMvc.perform(post("/api/v1/documents/generate")
                        .header("Authorization", "Bearer " + makerJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString())
                        .header("Idempotency-Key", "idem-live-e2e-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MAPPER.writeValueAsString(genBody)))
                .andExpect(status().isAccepted())
                .andReturn();
        String docId = MAPPER.readTree(genRes.getResponse().getContentAsString()).path("result").path("documentId").asText();

        // 3. Chờ luồng bất đồng bộ hoàn toàn tự động qua Kafka thật hoàn tất (tối đa 45s)
        GeneratedDocument completed = waitForDocumentProcessing(docId, ProcessingStatus.COMPLETED, Duration.ofSeconds(45));
        assertEquals(DocumentBusinessStatus.READY_FOR_APPROVAL, completed.getBusinessStatus());
        assertNotNull(completed.getDocxS3Key());
        assertNotNull(completed.getPdfS3Key());
        assertTrue(completed.getPdfPageCount() >= 1);

        // Xác minh cả 2 OutboxEvent (DOCX + PDF) đều đã PUBLISHED lên Kafka thật
        List<OutboxEvent> outboxEvents = outboxEventRepository.findAll();
        assertEquals(2, outboxEvents.size());
        assertTrue(outboxEvents.stream().allMatch(e -> e.getStatus() == OutboxStatus.PUBLISHED));

        // Xác minh snapshot đóng băng đầy đủ versionId + SHA-256 trên MinIO thật
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> assetsSnap = (Map<String, Map<String, Object>>) completed.getSnapshotPayload().get("assets");
        assertEquals(logoInfo.getVersionId(), assetsSnap.get("logo").get("versionId"));
        assertEquals(logoInfo.getChecksumSha256(), assetsSnap.get("logo").get("checksumSha256"));

        // 4. Duplicate Kafka Event: gửi lại event đã xử lý lên Kafka thật -> worker bỏ qua, không tăng attemptCount
        ConversionJob docxJob = jobRepository.findAll().stream()
                .filter(j -> j.getDocumentId().equals(docId) && j.getJobType() == JobType.DOCX_GEN)
                .findFirst().orElseThrow();
        int attemptsBeforeDup = docxJob.getAttemptCount();
        String docxKeyBeforeDup = completed.getDocxS3Key();
        kafkaTemplate.send(KafkaTopicConfig.DOC_GENERATION_TOPIC, docId, Map.of("documentId", docId, "jobId", docxJob.getId())).get();
        Thread.sleep(1500);
        assertEquals(attemptsBeforeDup, jobRepository.findById(docxJob.getId()).orElseThrow().getAttemptCount());
        assertEquals(docxKeyBeforeDup, documentRepository.findById(docId).orElseThrow().getDocxS3Key());

        // 5. Checker Approve + Release qua HTTP thật
        mockMvc.perform(post("/api/v1/documents/" + docId + "/approve")
                        .header("Authorization", "Bearer " + checkerJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Đã duyệt live E2E\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.businessStatus").value("APPROVED"));

        mockMvc.perform(post("/api/v1/documents/" + docId + "/release")
                        .header("Authorization", "Bearer " + checkerJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.businessStatus").value("RELEASED"));

        // 6. Customer lấy Presigned URL thật từ MinIO và tải trực tiếp file PDF về xác minh bằng PDFBox + SHA-256
        MvcResult dlRes = mockMvc.perform(get("/api/v1/documents/" + docId + "/download")
                        .param("format", "PDF")
                        .header("Authorization", "Bearer " + customerJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andReturn();
        String presignedUrl = MAPPER.readTree(dlRes.getResponse().getContentAsString()).path("result").path("presignedUrl").asText();
        assertTrue(presignedUrl.startsWith("http://"));

        HttpResponse<byte[]> pdfHttp = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(presignedUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, pdfHttp.statusCode(), "Tải PDF từ MinIO Presigned URL phải trả 200 OK");
        assertEquals(completed.getPdfChecksumSha256(), S3DocumentStorageAdapter.sha256Hex(pdfHttp.body()));
        try (PDDocument pd = Loader.loadPDF(pdfHttp.body())) {
            String pdfText = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertTrue(pdfText.contains("Trịnh Văn Quang Live"));
            assertTrue(pdfText.contains("Hai tỷ năm trăm triệu đồng"));
            assertFalse(pdfText.contains("{{"));
        }
    }

    // --- 2. MINIO VERSIONING: GHI ĐÈ OBJECT TRÊN MINIO THẬT NHƯNG RETRY VẪN TẢI ĐÚNG BẢN V1 GỐC ---

    @Test
    void test2_minioVersioningPreservesExactV1AssetOnRetryAfterOverwrite() throws Exception {
        String key = "assets/logo/versioned-logo.png";
        StoredObjectInfo v1 = storagePort.putBytes(key, logoPng, "image/png");
        assertNotNull(v1.getVersionId());

        Map<String, Object> frozenSnapshot = Map.of("assets", Map.of(
                "logo", Map.of(
                        "assetType", "LOGO",
                        "objectKey", key,
                        "versionId", v1.getVersionId(),
                        "checksumSha256", v1.getChecksumSha256(),
                        "contentType", "image/png",
                        "targetWidthPx", 120,
                        "targetHeightPx", 40)));

        // Ghi đè cùng key trên MinIO thật thành ảnh mới (V2)
        byte[] logoV2 = createSampleImage(240, 80, "png", Color.ORANGE, "NEW LOGO V2");
        StoredObjectInfo v2 = storagePort.putBytes(key, logoV2, "image/png");
        assertNotEquals(v1.getVersionId(), v2.getVersionId());
        assertNotEquals(v1.getChecksumSha256(), v2.getChecksumSha256());

        // Retry nạp từ snapshot đã đóng băng -> kéo đúng bản V1 từ MinIO và pass SHA-256!
        var restored = imageAssetResolver.loadFromFrozenSnapshot(frozenSnapshot);
        assertEquals(1, restored.size());
        assertEquals(v1.getChecksumSha256(), S3DocumentStorageAdapter.sha256Hex(restored.get("logo").getBytes()));
    }

    // --- 3. LIVE REDIS 7 + JWT SECURITY + GATEWAY TRUST + FAULT INJECTION (STOP/RESTART REDIS) ---

    @Test
    void test3_liveSecurityFilterJwtExpirationRedisRevocationBanAndRedisRestart() throws Exception {
        // 1. Token hết hạn -> 401 Unauthorized
        String expiredJwt = signJwt("sub-exp", "exp_user", List.of("ADMIN"), -60);
        mockMvc.perform(get("/api/v1/documents/non-existent")
                        .header("Authorization", "Bearer " + expiredJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized());

        // 2. Sai role (CUSTOMER gọi API ADMIN) -> 403 Forbidden
        String custJwt = signJwt("sub-cust-sec", "cust_sec", List.of("CUSTOMER"), 300);
        mockMvc.perform(post("/api/v1/documents/templates/1/publish")
                        .header("Authorization", "Bearer " + custJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());

        // 3. Revoke jti trên Redis 7 thật -> 401 "Session has been logged out"
        String jti = "jti-" + UUID.randomUUID();
        String activeJwt = signJwtWithJti("sub-rev-1", "rev_user", List.of("ADMIN"), 300, jti);
        redisTemplate.opsForValue().set(SecurityConstants.REVOKED_JTI_KEY_PREFIX + jti, "1", Duration.ofMinutes(5));
        mockMvc.perform(get("/api/v1/documents/non-existent")
                        .header("Authorization", "Bearer " + activeJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Session has been logged out"));

        // 4. Ban account trên Redis 7 thật -> 403 (code 1408)
        String bannedJwt = signJwt("sub-banned-1", "banned_user", List.of("ADMIN"), 300);
        redisTemplate.opsForValue().set(SecurityConstants.CUSTOMER_STATUS_KEY_PREFIX + "sub-banned-1", "BANNED", Duration.ofMinutes(5));
        mockMvc.perform(get("/api/v1/documents/non-existent")
                        .header("Authorization", "Bearer " + bannedJwt)
                        .header("X-Request-Id", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(1408));

        // 5. GatewayInternalSecretValidator constant-time trust check
        assertTrue(GatewayInternalSecretValidator.isValid("gateway-secret-2026", "gateway-secret-2026"));
        assertFalse(GatewayInternalSecretValidator.isValid("gateway-secret-2026", "wrong-secret"));

        // 6. Fault Injection: Ngắt Redis 7 thật -> RedisJwtSecurityFilter fail-closed 401 -> Khởi động lại Redis -> phục hồi đi qua filter (trả 404 DOC_NOT_FOUND)
        String validAdminJwt = signJwt("sub-admin-ok", "admin_ok", List.of("ADMIN"), 300);
        REDIS.stop();
        try {
            mockMvc.perform(get("/api/v1/documents/non-existent")
                            .header("Authorization", "Bearer " + validAdminJwt)
                            .header("X-Request-Id", UUID.randomUUID().toString()))
                    .andExpect(status().isUnauthorized());
        } finally {
            REDIS.start();
        }
        // Chờ Lettuce reconnect và kiểm chứng phục hồi
        waitUntil(() -> {
            try {
                int code = mockMvc.perform(get("/api/v1/documents/non-existent")
                                .header("Authorization", "Bearer " + validAdminJwt)
                                .header("X-Request-Id", UUID.randomUUID().toString()))
                        .andReturn().getResponse().getStatus();
                return code == 404; // Qua hết JWT + Redis filter, vào tới Controller và trả DOC_NOT_FOUND
            } catch (Exception e) {
                return false;
            }
        }, Duration.ofSeconds(15));
    }

    // --- 4. FAULT INJECTION: NGẮT GOTENBERG 8 THẬT -> RETRY_WAIT (TRANSIENT) -> KHỞI ĐỘNG LẠI -> RETRY THÀNH CÔNG VỚI FENCING TOKEN ---

    @Test
    void test4_faultInjectionGotenbergStopAndRestartRecoversWithFencingToken() throws Exception {
        byte[] sampleDocx = createMultiImageTemplate();
        StoredObjectInfo storedDocx = storagePort.putBytes("documents/FAULT/sub-f/DOC-F-1.docx", sampleDocx,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

        GeneratedDocument doc = documentRepository.save(GeneratedDocument.builder()
                .id("doc-fault-gotenberg")
                .documentNo("DOC-F-1")
                .idempotencyKey("idem-fault-gotenberg")
                .payloadHash("hash-f-1")
                .docTypeCode("MARGIN_CONTRACT")
                .requiresApproval(false)
                .businessRefId("REF-F-1")
                .ownerUserId("sub-f")
                .createdById("sub-maker-f")
                .createdByUsername("maker_f")
                .requestPayload(Map.of("source", "fault-test"))
                .docxS3Key(storedDocx.getObjectKey())
                .docxChecksumSha256(storedDocx.getChecksumSha256())
                .docxFileSize(storedDocx.getSizeBytes())
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.DOCX_STORED)
                .build());

        ConversionJob pdfJob = jobRepository.save(ConversionJob.builder()
                .documentId(doc.getId())
                .jobType(JobType.PDF_CONVERT)
                .status(JobStatus.QUEUED)
                .attemptCount(0)
                .maxAttempts(5)
                .nextRetryAt(LocalDateTime.now().minusSeconds(1))
                .build());

        // 1. Ngắt Gotenberg 8 thật -> PdfConversionWorker gặp lỗi kết nối -> RETRY_WAIT (TRANSIENT, fencingToken=1)
        GOTENBERG.stop();
        try {
            pdfWorker.processPdfJob(pdfJob.getId());
            ConversionJob afterFault = jobRepository.findById(pdfJob.getId()).orElseThrow();
            assertEquals(JobStatus.RETRY_WAIT, afterFault.getStatus());
            assertEquals(ErrorCategory.TRANSIENT, afterFault.getErrorCategory());
            assertEquals(1L, afterFault.getFencingToken());
        } finally {
            GOTENBERG.start();
        }

        // 2. Sau khi Gotenberg 8 khởi động lại -> chạy retry -> fencingToken tăng lên 2 và hoàn tất COMPLETED + AUTO_APPROVED
        ConversionJob readyForRetry = jobRepository.findById(pdfJob.getId()).orElseThrow();
        readyForRetry.setNextRetryAt(LocalDateTime.now().minusSeconds(1));
        jobRepository.save(readyForRetry);

        pdfWorker.processPdfJob(pdfJob.getId());

        ConversionJob recovered = jobRepository.findById(pdfJob.getId()).orElseThrow();
        GeneratedDocument recoveredDoc = documentRepository.findById(doc.getId()).orElseThrow();
        assertEquals(JobStatus.SUCCEEDED, recovered.getStatus());
        assertEquals(2L, recovered.getFencingToken());
        assertEquals(ProcessingStatus.COMPLETED, recoveredDoc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.APPROVED, recoveredDoc.getBusinessStatus());
        assertTrue(recoveredDoc.getPdfS3Key().contains("-t2.pdf"));
    }

    // --- HELPERS ---

    private void ensureBucketWithVersioning() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(LIVE_BUCKET).build());
        } catch (S3Exception ex) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(LIVE_BUCKET).build());
        }
        s3Client.putBucketVersioning(PutBucketVersioningRequest.builder()
                .bucket(LIVE_BUCKET)
                .versioningConfiguration(VersioningConfiguration.builder().status(BucketVersioningStatus.ENABLED).build())
                .build());
    }

    private GeneratedDocument waitForDocumentProcessing(String docId, ProcessingStatus expected, Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            GeneratedDocument doc = documentRepository.findById(docId).orElseThrow();
            if (doc.getProcessingStatus() == expected) {
                return doc;
            }
            if (doc.getProcessingStatus().name().startsWith("FAILED_")) {
                fail("Document chuyển sang trạng thái lỗi " + doc.getProcessingStatus()
                        + ": code=" + doc.getErrorCode() + ", msg=" + doc.getErrorMessage());
            }
            Thread.sleep(300);
        }
        GeneratedDocument last = documentRepository.findById(docId).orElseThrow();
        fail("Timeout chờ document đạt " + expected + ", trạng thái hiện tại=" + last.getProcessingStatus());
        return last;
    }

    private void waitUntil(java.util.function.BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(300);
        }
        fail("Timeout chờ điều kiện phục hồi sau fault injection");
    }

    private byte[] createMultiImageTemplate() throws Exception {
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

    private static String signJwt(String sub, String username, List<String> roles, long ttlSeconds) throws Exception {
        return signJwtWithJti(sub, username, roles, ttlSeconds, "jti-" + UUID.randomUUID());
    }

    private static String signJwtWithJti(String sub, String username, List<String> roles, long ttlSeconds, String jti) throws Exception {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String headerJson = "{\"alg\":\"RS256\",\"typ\":\"JWT\"}";
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", sub);
        claims.put("preferred_username", username);
        claims.put("jti", jti);
        claims.put("iat", now - 5);
        claims.put("exp", now + ttlSeconds);
        claims.put("realm_access", Map.of("roles", roles));
        String payloadJson = MAPPER.writeValueAsString(claims);

        String signingInput = enc.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                + "." + enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign((PrivateKey) RSA_KEY_PAIR.getPrivate());
        sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + enc.encodeToString(sig.sign());
    }

    private static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static int findFreePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
