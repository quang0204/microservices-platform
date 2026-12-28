package com.quang.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.function.Predicate;

// Bộ lọc dùng chung cho mọi Microservice: chặn ngay Access Token bị logout (jti/revoked_before) hoặc bị khóa tài khoản
@Slf4j
@RequiredArgsConstructor
public class RedisJwtSecurityFilter extends OncePerRequestFilter {

    private final StringRedisTemplate redis;
    private final Predicate<String> blockedAccountChecker;

    // Mặc định kiểm tra trực tiếp key trạng thái trên Redis (dùng cho Business Service không có DB identity)
    public static RedisJwtSecurityFilter withRedisOnlyStatusCheck(StringRedisTemplate redis) {
        return new RedisJwtSecurityFilter(redis, sub -> {
            String status = redis.opsForValue().get(SecurityConstants.CUSTOMER_STATUS_KEY_PREFIX + sub);
            return SecurityConstants.isBlockedStatus(status);
        });
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String jti = jwt.getId();
            String sub = jwt.getSubject();
            try {
                if (jti != null && !jti.isBlank() && Boolean.TRUE.equals(
                        redis.hasKey(SecurityConstants.REVOKED_JTI_KEY_PREFIX + jti))) {
                    writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED,
                            401, "Session has been logged out");
                    return;
                }
                if (sub != null && !sub.isBlank()) {
                    String revokedVal = redis.opsForValue().get(
                            SecurityConstants.REVOKED_BEFORE_KEY_PREFIX + sub);
                    if (revokedVal != null) {
                        long revokedBefore = Long.parseLong(revokedVal);
                        Instant issuedAt = jwt.getIssuedAt();
                        long tokenIat = issuedAt != null ? issuedAt.getEpochSecond() : 0L;
                        if (tokenIat <= revokedBefore) {
                            writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED,
                                    401, "Session has been revoked or account locked");
                            return;
                        }
                    }
                    if (blockedAccountChecker != null && blockedAccountChecker.test(sub)) {
                        writeJsonError(response, HttpServletResponse.SC_FORBIDDEN,
                                1408, "Your account has been suspended or banned");
                        return;
                    }
                }
            } catch (Exception ex) {
                log.error("[RedisJwtSecurityFilter] Redis check failed, blocking request: {}", ex.getMessage());
                writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED,
                        401, "Session has been revoked or account locked");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private void writeJsonError(HttpServletResponse response, int httpStatus, int code, String message) throws IOException {
        response.setStatus(httpStatus);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"code\":" + code + ",\"message\":\"" + message + "\"}");
    }
}
