package com.quang.business_service.document;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quang.business_service.client.IdentityUserClient;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.repository.*;
import com.quang.business_service.document.worker.DocxGenerationWorker;
import com.quang.business_service.document.worker.PdfConversionWorker;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.ByteArrayOutputStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

// Phase 6.1 — Gateway + Keycloak 26.1.0 E2E Integration Test:
// - Khởi chạy container quay.io/keycloak/keycloak:26.1.0 thật (--import-realm), xác thực JWT/JWKS thật xuyên mạng (KHÔNG mock JwtDecoder)
// - Khởi chạy tiến trình api-gateway riêng biệt (java -jar api-gateway-1.0.0-SNAPSHOT.jar)
// - Kiểm tra Gateway Trust & Bypass (gọi trực tiếp business-service không có X-Internal-Secret -> 403 code 1024)
// - Kiểm tra Maker-Checker và Download Authorization xuyên API Gateway + MinIO thật + Gotenberg 8 thật
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "gateway.trust-enforced=true",
                "gateway.internal-secret=phase61-gw-secret-2026"
        })
@ActiveProfiles("test")
@Testcontainers
class GatewayKeycloakE2eIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String LIVE_BUCKET = "phase61-bank-bucket";
    private static final String REALM = "identity-realm";
    private static final String GW_SECRET = "phase61-gw-secret-2026";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private static Process gatewayProcess;
    private static int gatewayPort;

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("business_phase61_db")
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
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379)
            .waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofSeconds(30)));

    @Container
    static final GenericContainer<?> GOTENBERG = new GenericContainer<>("gotenberg/gotenberg:8")
            .withExposedPorts(3000)
            .waitingFor(Wait.forHttp("/health").forPort(3000).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>("quay.io/keycloak/keycloak:26.1.0")
            .withCommand("start-dev", "--import-realm")
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
            .withEnv("KC_HTTP_PORT", "8080")
            .withFileSystemBind(
                    Path.of("..", "keycloak", "realm-export.json").toAbsolutePath().normalize().toString(),
                    "/opt/keycloak/data/import/realm-export.json",
                    BindMode.READ_ONLY)
            .withExposedPorts(8080)
            .waitingFor(Wait.forHttp("/realms/" + REALM + "/.well-known/openid-configuration")
                    .forPort(8080).forStatusCode(200).withStartupTimeout(Duration.ofSeconds(120)));

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);

        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri",
                () -> keycloakBaseUrl() + "/realms/" + REALM);

        registry.add("aws.region", () -> "us-east-1");
        registry.add("aws.access-key", () -> "minioadmin");
        registry.add("aws.secret-key", () -> "minioadmin");
        registry.add("aws.s3.bucket", () -> LIVE_BUCKET);
        registry.add("aws.s3.endpoint", () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("aws.s3.path-style-access", () -> "true");
        registry.add("aws.s3.sse-enabled", () -> "false");

        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("gotenberg.base-url", () -> "http://" + GOTENBERG.getHost() + ":" + GOTENBERG.getMappedPort(3000));
    }

    @LocalServerPort int businessPort;
    @Autowired S3Client s3Client;
    @Autowired DocxGenerationWorker docxWorker;
    @Autowired PdfConversionWorker pdfWorker;
    @Autowired DocumentTemplateRepository templateRepository;
    @Autowired GeneratedDocumentRepository documentRepository;
    @Autowired ConversionJobRepository jobRepository;
    @Autowired OutboxEventRepository outboxEventRepository;
    @Autowired DocumentAuditLogRepository auditLogRepository;

    @MockitoBean IdentityUserClient identityUserClient;
    @MockitoBean KafkaTemplate<String, Object> kafkaTemplate;

    @AfterAll
    static void stopGatewayProcess() {
        if (gatewayProcess != null && gatewayProcess.isAlive()) {
            gatewayProcess.destroyForcibly();
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        ensureBucket();
        auditLogRepository.deleteAll();
        outboxEventRepository.deleteAll();
        jobRepository.deleteAll();
        documentRepository.deleteAll();
        templateRepository.deleteAll();

        if (gatewayProcess == null || !gatewayProcess.isAlive()) {
            startSeparateApiGatewayProcess();
        }
    }

    @Test
    void fullGatewayAndKeycloak26EndToEndWithBypassProtectionMakerCheckerAndDownloadAuth() throws Exception {
        // 1. Khởi tạo public client + 4 user thật trong Keycloak 26.1.0 và lấy real JWT (JWKS thật)
        String kcAdminToken = fetchKeycloakAdminToken();
        ensureDirectGrantClient(kcAdminToken, "e2e-direct-client");

        String adminSub = createKeycloakUserWithRole(kcAdminToken, "e2e_admin", "Admin@123", "ADMIN");
        String makerSub = createKeycloakUserWithRole(kcAdminToken, "e2e_maker", "Maker@123", "MAKER");
        String checkerSub = createKeycloakUserWithRole(kcAdminToken, "e2e_checker", "Checker@123", "CHECKER");
        String custSub = createKeycloakUserWithRole(kcAdminToken, "e2e_customer", "Cust@123", "CUSTOMER");
        String otherCustSub = createKeycloakUserWithRole(kcAdminToken, "e2e_other_cust", "Cust@123", "CUSTOMER");
        assertNotNull(adminSub);
        assertNotNull(makerSub);
        assertNotNull(checkerSub);
        assertNotNull(otherCustSub);

        String adminJwt = fetchUserJwt("e2e-direct-client", "e2e_admin", "Admin@123");
        String makerJwt = fetchUserJwt("e2e-direct-client", "e2e_maker", "Maker@123");
        String checkerJwt = fetchUserJwt("e2e-direct-client", "e2e_checker", "Checker@123");
        String custJwt = fetchUserJwt("e2e-direct-client", "e2e_customer", "Cust@123");
        String otherCustJwt = fetchUserJwt("e2e-direct-client", "e2e_other_cust", "Cust@123");

        String gwBase = "http://localhost:" + gatewayPort;
        String directBizBase = "http://localhost:" + businessPort + "/business";

        // 2. KIỂM TRA GATEWAY BYPASS: gọi trực tiếp business-service không có X-Internal-Secret -> 403 (code 1024)
        HttpResponse<String> bypassRes = HTTP.send(HttpRequest.newBuilder(URI.create(directBizBase + "/api/v1/documents/any-id"))
                .header("Authorization", "Bearer " + adminJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, bypassRes.statusCode(), "Gọi trực tiếp business-service bypass Gateway phải bị chặn 403");
        assertTrue(bypassRes.body().contains("1024"));

        // Sai X-Internal-Secret -> 403
        HttpResponse<String> fakeSecretRes = HTTP.send(HttpRequest.newBuilder(URI.create(directBizBase + "/api/v1/documents/any-id"))
                .header("Authorization", "Bearer " + adminJwt)
                .header("X-Internal-Secret", "forged-secret")
                .header("X-Request-Id", UUID.randomUUID().toString())
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, fakeSecretRes.statusCode());

        // 3. KIỂM TRA GATEWAY AUTH & RBAC XUYÊN MẠNG (JWKS thật từ Keycloak 26.1.0)
        HttpResponse<String> noTokenRes = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/any-id"))
                .header("X-Request-Id", UUID.randomUUID().toString())
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, noTokenRes.statusCode());

        HttpResponse<String> custForbiddenAdmin = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/templates/1/publish"))
                .header("Authorization", "Bearer " + custJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, custForbiddenAdmin.statusCode(), "Gateway phải chặn CUSTOMER truy cập endpoint ADMIN");

        // 4. ADMIN upload & publish template DOCX qua API Gateway thật
        String ruleConfigJson = MAPPER.writeValueAsString(Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customerName", "creditLimit")),
                "formattingConfig", Map.of(
                        "creditLimit", Map.of("type", "VND", "targetField", "credit_limit_vnd", "wordsField", "credit_limit_words"))));
        HttpResponse<String> uploadRes = uploadTemplateMultipart(gwBase + "/api/v1/documents/templates", adminJwt,
                "MARGIN_CONTRACT", "DECLARATIVE_V1", ruleConfigJson, createSampleDocx());
        assertEquals(201, uploadRes.statusCode(), "Upload template qua Gateway phải 201: " + uploadRes.body());
        Long tplId = MAPPER.readTree(uploadRes.body()).path("result").path("id").asLong();

        HttpResponse<String> pubRes = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/templates/" + tplId + "/publish"))
                .header("Authorization", "Bearer " + adminJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, pubRes.statusCode(), "Publish template qua Gateway phải 200: " + pubRes.body());

        // 5. MAKER gửi yêu cầu Generate qua API Gateway thật
        Map<String, Object> genBody = Map.of(
                "documentTypeCode", "MARGIN_CONTRACT",
                "businessRefId", "GW-KC-001",
                "ownerUserId", custSub,
                "payload", Map.of("customerName", "Khách Hàng Keycloak 26", "creditLimit", 1_500_000_000L));
        HttpResponse<String> genRes = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/generate"))
                .header("Authorization", "Bearer " + makerJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .header("Idempotency-Key", "idem-gw-kc-001")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(genBody)))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(202, genRes.statusCode(), "Generate qua Gateway phải 202: " + genRes.body());
        String docId = MAPPER.readTree(genRes.body()).path("result").path("documentId").asText();

        // Chạy workers (MinIO thật + Gotenberg 8 thật)
        ConversionJob docxJob = jobRepository.findAll().stream()
                .filter(j -> j.getDocumentId().equals(docId) && j.getJobType() == JobType.DOCX_GEN).findFirst().orElseThrow();
        docxWorker.processDocxJob(docxJob.getId());
        ConversionJob pdfJob = jobRepository.findAll().stream()
                .filter(j -> j.getDocumentId().equals(docId) && j.getJobType() == JobType.PDF_CONVERT).findFirst().orElseThrow();
        pdfWorker.processPdfJob(pdfJob.getId());

        GeneratedDocument ready = documentRepository.findById(docId).orElseThrow();
        assertEquals(ProcessingStatus.COMPLETED, ready.getProcessingStatus());

        // 6. MAKER-CHECKER XUYÊN GATEWAY: Maker không được tự duyệt (403); Checker duyệt & phát hành (200)
        HttpResponse<String> makerSelfApprove = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/" + docId + "/approve"))
                .header("Authorization", "Bearer " + makerJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"comment\":\"self\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, makerSelfApprove.statusCode());

        HttpResponse<String> checkerApprove = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/" + docId + "/approve"))
                .header("Authorization", "Bearer " + checkerJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"comment\":\"Checker duyệt qua Gateway\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, checkerApprove.statusCode());

        HttpResponse<String> checkerRelease = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/" + docId + "/release"))
                .header("Authorization", "Bearer " + checkerJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, checkerRelease.statusCode());

        // 7. DOWNLOAD AUTHORIZATION XUYÊN GATEWAY: Customer khác (IDOR) bị chặn 403; đúng Owner Customer tải thành công PDF thật
        HttpResponse<String> otherCustDownload = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/" + docId + "/download?format=PDF"))
                .header("Authorization", "Bearer " + otherCustJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, otherCustDownload.statusCode(), "Customer khác không được tải tài liệu của người khác (IDOR)");

        HttpResponse<String> ownerDownload = HTTP.send(HttpRequest.newBuilder(URI.create(gwBase + "/api/v1/documents/" + docId + "/download?format=PDF"))
                .header("Authorization", "Bearer " + custJwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, ownerDownload.statusCode(), "Owner Customer tải qua Gateway phải 200: " + ownerDownload.body());
        String presignedUrl = MAPPER.readTree(ownerDownload.body()).path("result").path("presignedUrl").asText();

        HttpResponse<byte[]> pdfBytesRes = HTTP.send(HttpRequest.newBuilder(URI.create(presignedUrl)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, pdfBytesRes.statusCode());
        try (PDDocument pd = Loader.loadPDF(pdfBytesRes.body())) {
            String text = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertTrue(text.contains("Khách Hàng Keycloak 26"));
            assertTrue(text.contains("Một tỷ năm trăm triệu đồng"));
        }
    }

    // --- KEYCLOAK & GATEWAY PROCESS HELPERS ---

    private void startSeparateApiGatewayProcess() throws Exception {
        Path jarPath = Path.of("..", "api-gateway", "target", "api-gateway-1.0.0-SNAPSHOT.jar").toAbsolutePath().normalize();
        assertTrue(Files.exists(jarPath), "Cần build api-gateway jar trước: " + jarPath);

        gatewayPort = findFreePort();
        Path gwLog = Path.of("target", "api-gateway-e2e.log").toAbsolutePath();
        Files.createDirectories(gwLog.getParent());
        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder pb = new ProcessBuilder(
                javaBin, "-jar", jarPath.toString(),
                "--server.port=" + gatewayPort,
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=" + keycloakBaseUrl() + "/realms/" + REALM,
                "--spring.data.redis.host=" + REDIS.getHost(),
                "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                "--gateway.rate-limit.enabled=false");
        Map<String, String> env = pb.environment();
        env.put("PORT", String.valueOf(gatewayPort));
        env.put("KEYCLOAK_ISSUER_URI", keycloakBaseUrl() + "/realms/" + REALM);
        env.put("BUSINESS_SERVICE_URI", "http://localhost:" + businessPort);
        env.put("GATEWAY_INTERNAL_SECRET", GW_SECRET);
        env.put("REDIS_HOST", REDIS.getHost());
        env.put("REDIS_PORT", String.valueOf(REDIS.getMappedPort(6379)));
        env.put("GATEWAY_RATE_LIMIT_ENABLED", "false");
        env.put("OTEL_TRACING_SAMPLING_PROBABILITY", "0.0");
        pb.redirectErrorStream(true);
        pb.redirectOutput(gwLog.toFile());
        gatewayProcess = pb.start();

        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            if (!gatewayProcess.isAlive()) {
                String out = Files.exists(gwLog) ? Files.readString(gwLog, StandardCharsets.UTF_8) : "";
                fail("API Gateway process thoát sớm:\n" + out);
            }
            try {
                HttpResponse<String> h = HTTP.send(HttpRequest.newBuilder(
                        URI.create("http://localhost:" + gatewayPort + "/actuator/health")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                if (h.statusCode() == 200) return;
            } catch (Exception ignored) {
            }
            Thread.sleep(500);
        }
        String out = Files.exists(gwLog) ? Files.readString(gwLog, StandardCharsets.UTF_8) : "";
        fail("Timeout chờ API Gateway riêng khởi động trên port " + gatewayPort + "\nLog:\n" + out);
    }

    private static String keycloakBaseUrl() {
        return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
    }

    private String fetchKeycloakAdminToken() throws Exception {
        String form = "grant_type=password&client_id=admin-cli&username=admin&password=admin";
        HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/realms/master/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, res.statusCode(), "Lấy Keycloak admin token thất bại: " + res.body());
        return MAPPER.readTree(res.body()).path("access_token").asText();
    }

    private void ensureDirectGrantClient(String adminToken, String clientId) throws Exception {
        String body = MAPPER.writeValueAsString(Map.of(
                "clientId", clientId,
                "enabled", true,
                "publicClient", true,
                "directAccessGrantsEnabled", true,
                "protocol", "openid-connect"));
        HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/admin/realms/" + REALM + "/clients"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(res.statusCode() == 201 || res.statusCode() == 409, "Tạo client Keycloak thất bại: " + res.statusCode() + " " + res.body());
    }

    private String createKeycloakUserWithRole(String adminToken, String username, String password, String roleName) throws Exception {
        Map<String, Object> user = Map.of(
                "username", username,
                "email", username + "@lps.vn",
                "firstName", username,
                "lastName", "Test",
                "enabled", true,
                "emailVerified", true,
                "credentials", List.of(Map.of("type", "password", "value", password, "temporary", false)));
        HttpResponse<String> createRes = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/admin/realms/" + REALM + "/users"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(user))).build(), HttpResponse.BodyHandlers.ofString());
        assertTrue(createRes.statusCode() == 201 || createRes.statusCode() == 409);

        HttpResponse<String> findRes = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/admin/realms/" + REALM + "/users?exact=true&username=" + URLEncoder.encode(username, StandardCharsets.UTF_8)))
                .header("Authorization", "Bearer " + adminToken)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        String userId = MAPPER.readTree(findRes.body()).get(0).path("id").asText();

        HttpResponse<String> roleRes = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/admin/realms/" + REALM + "/roles/" + roleName))
                .header("Authorization", "Bearer " + adminToken)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, roleRes.statusCode());
        JsonNode roleObj = MAPPER.readTree(roleRes.body());

        String assignBody = MAPPER.writeValueAsString(List.of(Map.of(
                "id", roleObj.path("id").asText(),
                "name", roleObj.path("name").asText())));
        HttpResponse<String> assignRes = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/admin/realms/" + REALM + "/users/" + userId + "/role-mappings/realm"))
                .header("Authorization", "Bearer " + adminToken)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(assignBody)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(204, assignRes.statusCode());
        return userId;
    }

    private String fetchUserJwt(String clientId, String username, String password) throws Exception {
        String form = "grant_type=password&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&username=" + URLEncoder.encode(username, StandardCharsets.UTF_8)
                + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8);
        HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(
                URI.create(keycloakBaseUrl() + "/realms/" + REALM + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, res.statusCode(), "Lấy JWT cho " + username + " thất bại: " + res.body());
        return MAPPER.readTree(res.body()).path("access_token").asText();
    }

    private HttpResponse<String> uploadTemplateMultipart(
            String url, String jwt, String docType, String ruleKey, String ruleConfigJson, byte[] docx) throws Exception {
        String boundary = "----gw-e2e-" + UUID.randomUUID();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeFormField(out, boundary, "docTypeCode", docType);
        writeFormField(out, boundary, "name", "Gateway E2E Template");
        writeFormField(out, boundary, "requiresApproval", "true");
        writeFormField(out, boundary, "ruleKey", ruleKey);
        writeFormField(out, boundary, "ruleConfigJson", ruleConfigJson);
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"gw-e2e.docx\"\r\n"
                + "Content-Type: application/vnd.openxmlformats-officedocument.wordprocessingml.document\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(docx);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        return HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + jwt)
                .header("X-Request-Id", UUID.randomUUID().toString())
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())).build(), HttpResponse.BodyHandlers.ofString());
    }

    private void writeFormField(ByteArrayOutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    private byte[] createSampleDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("HỢP ĐỒNG KÝ QUỸ — {{document_no}}");
            doc.createParagraph().createRun().setText("Khách hàng: {{customerName}}");
            doc.createParagraph().createRun().setText("Hạn mức: {{credit_limit_vnd}} ({{credit_limit_words}})");
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private void ensureBucket() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(LIVE_BUCKET).build());
        } catch (S3Exception ex) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(LIVE_BUCKET).build());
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
