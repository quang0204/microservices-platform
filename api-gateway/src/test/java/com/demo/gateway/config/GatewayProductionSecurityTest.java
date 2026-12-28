package com.demo.gateway.config;

import com.demo.gateway.filter.RateLimitFilter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

// Phase 8A Gateway Security Tests: startup fail-fast + chống X-Forwarded-For spoofing + bucket /documents/generate
class GatewayProductionSecurityTest {

    @Test
    void gatewayProdValidatorRejectsWeakSecretAndPublicSwagger() {
        String strong = "gateway-prod-secret-minimum-32-chars-2026-lps";
        assertThrows(IllegalStateException.class, () -> GatewayProductionStartupValidator.validateProductionConfig("", false));
        assertThrows(IllegalStateException.class, () -> GatewayProductionStartupValidator.validateProductionConfig("weak", false));
        assertThrows(IllegalStateException.class, () -> GatewayProductionStartupValidator.validateProductionConfig(strong, true));
        assertThrows(IllegalStateException.class, () -> GatewayProductionStartupValidator.validateProductionConfig(strong, false, "*"));
        assertThrows(IllegalStateException.class, () -> GatewayProductionStartupValidator.validateProductionConfig(
                strong, false, "https://app.bank.vn", "http://localhost:8080", "http://business-service:8082"));
        assertDoesNotThrow(() -> GatewayProductionStartupValidator.validateProductionConfig(
                strong, false, "https://app.bank.vn", "http://identity-service:8080", "http://business-service:8082"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rateLimitFilterBypassesWebSocketUsesAdminBucketAndFailsOpenOnRedisError() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        RateLimitFilter filter = new RateLimitFilter(redis);
        ReflectionTestUtils.setField(filter, "enabled", true);
        ReflectionTestUtils.setField(filter, "defaultRpm", 120);
        ReflectionTestUtils.setField(filter, "authRpm", 20);
        ReflectionTestUtils.setField(filter, "documentGenerateRpm", 30);
        ReflectionTestUtils.setField(filter, "adminRpm", 60);
        ReflectionTestUtils.setField(filter, "trustForwardedFor", false);

        // 1. WebSocket handshake must NOT be rate limited
        MockServerWebExchange wsExchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/ws/notifications/stream").build());
        filter.filter(wsExchange, ex -> Mono.empty()).block();
        verify(ops, never()).increment(anyString());

        // 2. Admin endpoint uses dedicated admin bucket (60 RPM)
        when(ops.increment(anyString())).thenReturn(Mono.just(1L));
        when(redis.expire(anyString(), any())).thenReturn(Mono.just(true));
        MockServerWebExchange adminExchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/admin/users")
                        .remoteAddress(new InetSocketAddress("10.0.0.88", 5555))
                        .build());
        filter.filter(adminExchange, ex -> Mono.empty()).block();
        ArgumentCaptor<String> adminKey = ArgumentCaptor.forClass(String.class);
        verify(ops).increment(adminKey.capture());
        assertTrue(adminKey.getValue().startsWith("gw:rl:admin:10.0.0.88:"));
        assertEquals("60", adminExchange.getResponse().getHeaders().getFirst("X-RateLimit-Limit"));

        // 3. Redis outage fails open without crashing request
        when(ops.increment(anyString())).thenReturn(Mono.error(new RuntimeException("Redis connection refused")));
        MockServerWebExchange outageExchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/documents/123")
                        .remoteAddress(new InetSocketAddress("10.0.0.88", 5556))
                        .build());
        assertDoesNotThrow(() -> filter.filter(outageExchange, ex -> Mono.empty()).block());
    }

    @Test
    @SuppressWarnings("unchecked")
    void rateLimitFilterIgnoresSpoofedXForwardedForByDefaultAndUsesDocGenBucket() {
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenReturn(Mono.just(1L));
        when(redis.expire(anyString(), any())).thenReturn(Mono.just(true));

        RateLimitFilter filter = new RateLimitFilter(redis);
        ReflectionTestUtils.setField(filter, "enabled", true);
        ReflectionTestUtils.setField(filter, "defaultRpm", 120);
        ReflectionTestUtils.setField(filter, "authRpm", 20);
        ReflectionTestUtils.setField(filter, "documentGenerateRpm", 30);
        ReflectionTestUtils.setField(filter, "trustForwardedFor", false);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/documents/generate")
                        .remoteAddress(new InetSocketAddress("10.0.0.55", 12345))
                        .header("X-Forwarded-For", "1.2.3.4")
                        .build());
        WebFilterChain chain = ex -> Mono.empty();

        filter.filter(exchange, chain).block();

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(ops).increment(keyCaptor.capture());
        String usedKey = keyCaptor.getValue();
        assertTrue(usedKey.startsWith("gw:rl:doc-gen:10.0.0.55:"), "Phải bỏ qua X-Forwarded-For giả mạo và dùng bucket doc-gen: " + usedKey);
        assertEquals("30", exchange.getResponse().getHeaders().getFirst("X-RateLimit-Limit"));
    }
}
