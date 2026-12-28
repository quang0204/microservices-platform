package com.quang.business_service.config;

import com.quang.common.security.GatewayInternalSecretValidator;
import com.quang.common.security.JwtAuthenticationEntryPoint;
import com.quang.common.security.JwtUserContext;
import com.quang.common.security.KeycloakJwtAuthenticationConverter;
import com.quang.common.security.RedisJwtSecurityFilter;
import com.quang.common.security.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] SWAGGER_ENDPOINTS = {
            "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**"
    };

    private final JwtDecoder jwtDecoder;
    private final StringRedisTemplate redis;

    @Value("${gateway.internal-secret:}")
    private String gatewayInternalSecret;

    @Value("${gateway.trust-enforced:false}")
    private boolean gatewayTrustEnforced;

    @Value("${security.cors.allowed-origins:http://localhost:3000,http://localhost:8081}")
    private List<String> allowedOrigins;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) {
        http.cors(cors -> cors.configurationSource(corsConfigurationSource()));
        http.csrf(AbstractHttpConfigurer::disable);
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers(SWAGGER_ENDPOINTS).permitAll()
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .anyRequest().authenticated());
        http.oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.decoder(jwtDecoder)
                        .jwtAuthenticationConverter(KeycloakJwtAuthenticationConverter.toConverter()))
                .authenticationEntryPoint(new JwtAuthenticationEntryPoint()));
        // Chặn gọi trực tiếp bypass API Gateway khi bật gateway.trust-enforced=true
        http.addFilterBefore(gatewayTrustFilter(), BearerTokenAuthenticationFilter.class);
        // Kiểm tra ngay Access Token bị logout (jti/revoked_before) hoặc tài khoản đang bị ban trên Redis
        http.addFilterAfter(
                RedisJwtSecurityFilter.withRedisOnlyStatusCheck(redis),
                BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    private OncePerRequestFilter gatewayTrustFilter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                if (gatewayTrustEnforced) {
                    String path = request.getServletPath();
                    boolean isPublic = path != null && (path.startsWith("/actuator/health")
                            || path.startsWith("/actuator/info")
                            || path.startsWith("/swagger-ui")
                            || path.startsWith("/v3/api-docs"));
                    if (!isPublic) {
                        String incoming = request.getHeader(SecurityConstants.HEADER_INTERNAL_SECRET);
                        if (!GatewayInternalSecretValidator.isValid(gatewayInternalSecret, incoming)) {
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.getWriter().write(
                                    "{\"code\":1024,\"message\":\"Access Denied: Direct access is forbidden. Requests must originate from trusted API Gateway.\"}");
                            return;
                        }
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Request-Id", "Idempotency-Key"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    // Bean stateless giữ tương thích SpEL @currentUserService.isCurrentUserId(#userId)
    @Component("currentUserService")
    public static class JwtPrincipalSecurityHelper {
        public boolean isCurrentUserId(String targetUserId) {
            return JwtUserContext.isCurrentUserId(targetUserId);
        }

        public boolean hasRole(String role) {
            return JwtUserContext.hasRole(role);
        }
    }
}
