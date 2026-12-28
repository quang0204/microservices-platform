package com.quang.business_service.document;

import com.quang.business_service.config.ProductionSecurityStartupValidator;
import com.quang.common.security.GatewayInternalSecretValidator;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

// Phase 8A Security Acceptance Tests: startup fail-fast, secret validation, JWT/issuer/expired/JWKS fail-closed
class ProductionSecurityAcceptanceTest {

    @Test
    void prodProfileFailsFastWhenTrustDisabledOrSecretMissingOrWeakOrWildcardCors() {
        String strongSecret = "prod-secret-minimum-32-chars-2026-banking-platform";

        // 1. trust-enforced = false -> FAIL FAST
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityStartupValidator.validateProductionSecurity(false, strongSecret, List.of("https://app.lps.vn")));

        // 2. secret rỗng hoặc yếu (< 32 ký tự) -> FAIL FAST (và không lộ secret trong message)
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityStartupValidator.validateProductionSecurity(true, "", List.of("https://app.lps.vn")));
        IllegalStateException weakEx = assertThrows(IllegalStateException.class, () ->
                ProductionSecurityStartupValidator.validateProductionSecurity(true, "short-secret-123", List.of("https://app.lps.vn")));
        assertFalse(weakEx.getMessage().contains("short-secret-123"));

        // 3. CORS wildcard '*' ở prod -> FAIL FAST
        assertThrows(IllegalStateException.class, () ->
                ProductionSecurityStartupValidator.validateProductionSecurity(true, strongSecret, List.of("*")));

        // 4. Đủ điều kiện production -> PASS
        assertDoesNotThrow(() ->
                ProductionSecurityStartupValidator.validateProductionSecurity(true, strongSecret, List.of("https://app.lps.vn")));

        // 5. Dev profile không bị chặn
        MockEnvironment devEnv = new MockEnvironment().withProperty("dummy", "1");
        devEnv.setActiveProfiles("dev");
        ProductionSecurityStartupValidator devValidator = new ProductionSecurityStartupValidator(devEnv);
        ReflectionTestUtils.setField(devValidator, "gatewayTrustEnforced", false);
        ReflectionTestUtils.setField(devValidator, "gatewayInternalSecret", "");
        ReflectionTestUtils.setField(devValidator, "allowedOrigins", List.of("*"));
        assertDoesNotThrow(devValidator::validate);

        // 6. Prod profile qua Environment -> FAIL FAST khi thiếu secret
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        ProductionSecurityStartupValidator prodValidator = new ProductionSecurityStartupValidator(prodEnv);
        ReflectionTestUtils.setField(prodValidator, "gatewayTrustEnforced", true);
        ReflectionTestUtils.setField(prodValidator, "gatewayInternalSecret", "");
        ReflectionTestUtils.setField(prodValidator, "allowedOrigins", List.of("https://app.lps.vn"));
        assertThrows(IllegalStateException.class, prodValidator::validate);
    }

    @Test
    void jwtValidationRejectsInvalidSignatureExpiredTokenAndWrongKey() throws Exception {
        KeyPair kpA = genRsa();
        KeyPair kpB = genRsa();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) kpA.getPublic()).build();

        // 1. Token hợp lệ -> PASS
        String validToken = signRawJwt(kpA, "https://kc.lps.vn/realms/identity-realm", Instant.now().plusSeconds(300).getEpochSecond());
        Jwt decoded = decoder.decode(validToken);
        assertEquals("https://kc.lps.vn/realms/identity-realm", decoded.getIssuer().toString());

        // 2. Token hết hạn -> JwtException
        String expiredToken = signRawJwt(kpA, "https://kc.lps.vn/realms/identity-realm", Instant.now().minusSeconds(120).getEpochSecond());
        assertThrows(JwtException.class, () -> decoder.decode(expiredToken));

        // 3. Token ký bằng key khác (giả mạo / wrong issuer key) -> JwtException
        String forgedToken = signRawJwt(kpB, "https://evil.example/realms/fake", Instant.now().plusSeconds(300).getEpochSecond());
        assertThrows(JwtException.class, () -> decoder.decode(forgedToken));

        // 4. JWKS endpoint không truy cập được -> fail-closed (JwtException), tuyệt đối không chấp nhận token
        NimbusJwtDecoder unreachableJwks = NimbusJwtDecoder.withJwkSetUri("http://127.0.0.1:1/realms/x/protocol/openid-connect/certs").build();
        assertThrows(JwtException.class, () -> unreachableJwks.decode(validToken));
    }

    @Test
    void gatewayInternalSecretValidatorRejectsEmptyNullForgedAndRotatedSecrets() {
        String active = "prod-secret-v1-minimum-32-chars-banking-2026";
        String rotated = "prod-secret-v2-minimum-32-chars-banking-2026";
        assertTrue(GatewayInternalSecretValidator.isValid(active, active));
        assertFalse(GatewayInternalSecretValidator.isValid(active, rotated));
        assertFalse(GatewayInternalSecretValidator.isValid(active, null));
        assertFalse(GatewayInternalSecretValidator.isValid(active, ""));
        assertFalse(GatewayInternalSecretValidator.isValid("", active));
    }

    private KeyPair genRsa() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private String signRawJwt(KeyPair kp, String iss, long exp) throws Exception {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String header = enc.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        long iat = Instant.now().minusSeconds(10).getEpochSecond();
        String payloadJson = "{\"sub\":\"u1\",\"iss\":\"" + iss + "\",\"iat\":" + iat + ",\"exp\":" + exp + "}";
        String payload = enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String input = header + "." + payload;
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(kp.getPrivate());
        sig.update(input.getBytes(StandardCharsets.UTF_8));
        return input + "." + enc.encodeToString(sig.sign());
    }
}
