package com.demo.gateway.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GatewaySecurityConfigTest {

    @Mock
    private ReactiveStringRedisTemplate redis;
    @Mock
    private ReactiveValueOperations<String, String> valueOps;

    private GatewaySecurityConfig config;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        config = new GatewaySecurityConfig(redis);
    }

    @Test
    void gatewayRejectsOldTokenWhenCustomerIsBannedOrPendingDisable() {
        Jwt jwt = buildJwt("sub-banned", "jti-1", Instant.now().minusSeconds(30));
        when(redis.hasKey("auth:revoked_jti:jti-1")).thenReturn(Mono.just(false));
        when(valueOps.get("auth:revoked_before:sub-banned")).thenReturn(Mono.empty());
        when(valueOps.get("auth:customer_status:sub-banned")).thenReturn(Mono.just("BANNED"));

        Boolean revoked = invokeIsTokenRevoked(jwt).block();
        assertEquals(Boolean.TRUE, revoked);

        when(valueOps.get("auth:customer_status:sub-banned")).thenReturn(Mono.just("PENDING_KEYCLOAK_DISABLE"));
        assertEquals(Boolean.TRUE, invokeIsTokenRevoked(jwt).block());
    }

    @Test
    void gatewayChecksRevokedBeforeIndependentlyOfActiveStatus() {
        Jwt jwt = buildJwt("sub-active", "jti-2", Instant.now().minusSeconds(60));
        when(redis.hasKey("auth:revoked_jti:jti-2")).thenReturn(Mono.just(false));
        when(valueOps.get("auth:revoked_before:sub-active"))
                .thenReturn(Mono.just(String.valueOf(Instant.now().getEpochSecond())));
        when(valueOps.get("auth:customer_status:sub-active")).thenReturn(Mono.just("ACTIVE"));

        assertEquals(Boolean.TRUE, invokeIsTokenRevoked(jwt).block());
    }

    @Test
    void gatewayPropagatesRedisFailureForFailClosedFilter() {
        Jwt jwt = buildJwt("sub-any", "jti-3", Instant.now().minusSeconds(10));
        when(redis.hasKey("auth:revoked_jti:jti-3"))
                .thenReturn(Mono.error(new RedisConnectionFailureException("Redis down")));
        when(valueOps.get("auth:revoked_before:sub-any")).thenReturn(Mono.empty());
        when(valueOps.get("auth:customer_status:sub-any")).thenReturn(Mono.empty());

        assertThrows(RedisConnectionFailureException.class, () -> invokeIsTokenRevoked(jwt).block());
    }

    @Test
    void publicPostEndpointsDoesNotExposeInternalUserCreationButKeepsKeycloakRegister() {
        String[] publicPosts = (String[]) ReflectionTestUtils.getField(GatewaySecurityConfig.class, "PUBLIC_POST_ENDPOINTS");
        assertNotNull(publicPosts);
        assertFalse(java.util.Arrays.asList(publicPosts).contains("/user"),
                "POST /user must never be public at API Gateway");
        assertTrue(java.util.Arrays.asList(publicPosts).contains("/api/v1/auth/register"),
                "POST /api/v1/auth/register must remain the public registration endpoint");
    }

    @SuppressWarnings("unchecked")
    private Mono<Boolean> invokeIsTokenRevoked(Jwt jwt) {
        return (Mono<Boolean>) ReflectionTestUtils.invokeMethod(config, "isTokenRevoked", jwt);
    }

    private Jwt buildJwt(String sub, String jti, Instant issuedAt) {
        return Jwt.withTokenValue("mock-jwt")
                .header("alg", "RS256")
                .subject(sub)
                .jti(jti)
                .issuedAt(issuedAt)
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
    }
}
