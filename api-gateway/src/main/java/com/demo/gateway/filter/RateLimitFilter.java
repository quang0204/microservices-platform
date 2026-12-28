package com.demo.gateway.filter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class RateLimitFilter implements WebFilter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private final ReactiveStringRedisTemplate redis;

    @Value("${gateway.rate-limit.enabled:true}")
    private boolean enabled;

    @Value("${gateway.rate-limit.default-requests-per-minute:120}")
    private int defaultRpm;

    @Value("${gateway.rate-limit.auth-requests-per-minute:20}")
    private int authRpm;

    @Value("${gateway.rate-limit.document-generate-requests-per-minute:30}")
    private int documentGenerateRpm;

    @Value("${gateway.rate-limit.admin-requests-per-minute:60}")
    private int adminRpm;

    @Value("${gateway.rate-limit.trust-forwarded-for:false}")
    private boolean trustForwardedFor;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getURI().getRawPath();
        // Skip rate limiting for disabled mode, internal fallbacks, actuator probes, and WebSocket handshakes
        if (!enabled || (path != null && (path.startsWith("/fallback/")
                || path.startsWith("/actuator/")
                || path.startsWith("/ws/")))) {
            return chain.filter(exchange);
        }

        boolean isAuthPath = path != null && path.startsWith("/api/v1/auth/");
        boolean isDocGeneratePath = path != null && path.equals("/api/v1/documents/generate");
        boolean isAdminPath = path != null && (path.startsWith("/api/v1/admin/")
                || path.startsWith("/api/v1/documents/templates")
                || path.startsWith("/job_schedule/"));
        int limit;
        String bucket;
        if (isAuthPath) {
            limit = authRpm;
            bucket = "auth";
        } else if (isDocGeneratePath) {
            limit = documentGenerateRpm;
            bucket = "doc-gen";
        } else if (isAdminPath) {
            limit = adminRpm;
            bucket = "admin";
        } else {
            limit = defaultRpm;
            bucket = "default";
        }
        String clientIp = extractClientIp(exchange);
        long minuteSlot = System.currentTimeMillis() / 60_000L;
        String key = "gw:rl:" + bucket + ":" + clientIp + ":" + minuteSlot;

        return redis.opsForValue().increment(key)
                .flatMap(count -> {
                    Mono<Boolean> expireStep = count == 1L
                            ? redis.expire(key, WINDOW)
                            : Mono.just(true);
                    return expireStep.thenReturn(count);
                })
                .flatMap(count -> {
                    exchange.getResponse().getHeaders().set("X-RateLimit-Limit", String.valueOf(limit));
                    exchange.getResponse().getHeaders().set("X-RateLimit-Remaining",
                            String.valueOf(Math.max(0, limit - count)));

                    if (count > limit) {
                        log.warn("Rate limit exceeded: ip={}, path={}, count={}/{}", clientIp, path, count, limit);
                        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
                        byte[] bytes = "{\"status\":429,\"error\":\"Too many requests. Please slow down.\"}"
                                .getBytes(StandardCharsets.UTF_8);
                        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(bytes);
                        return exchange.getResponse().writeWith(Mono.just(buffer));
                    }
                    return chain.filter(exchange);
                })
                .onErrorResume(e -> {
                    // Fail open on transient Redis issues so gateway remains available, while logging clearly.
                    log.warn("RateLimit Redis check failed (allowing request): {}", e.getMessage());
                    return chain.filter(exchange);
                });
    }

    private String extractClientIp(ServerWebExchange exchange) {
        if (trustForwardedFor) {
            String forwardedFor = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                return forwardedFor.split(",")[0].trim();
            }
        }
        return extractRemoteIp(exchange.getRequest().getRemoteAddress());
    }

    private String extractRemoteIp(InetSocketAddress remoteAddress) {
        if (remoteAddress == null || remoteAddress.getAddress() == null) {
            return "unknown";
        }
        return remoteAddress.getAddress().getHostAddress();
    }
}
