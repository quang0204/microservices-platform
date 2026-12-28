package com.quang.identity_service.configuration;

import com.quang.common.security.GatewayInternalSecretValidator;
import com.quang.common.security.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Slf4j
@Component
public class GatewayInternalAuthFilter extends OncePerRequestFilter {

    @Value("${gateway.internal-secret}")
    private String expectedInternalSecret;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String path = request.getServletPath();
        boolean requiresInternalSecret = path != null && path.startsWith("/internal");

        if (requiresInternalSecret) {
            String incomingSecret = request.getHeader(SecurityConstants.HEADER_INTERNAL_SECRET);

            if (!GatewayInternalSecretValidator.isValid(expectedInternalSecret, incomingSecret)) {
                log.warn("Blocked unauthorized internal/partner access: path={}, ip={}",
                        path, request.getRemoteAddr());
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.getWriter().write("""
                        {"code": 403, "message": "Access Denied: Direct access is forbidden. Requests must originate from trusted API Gateway or internal service."}
                        """);
                return;
            }
        }

        filterChain.doFilter(request, response);
    }
}
