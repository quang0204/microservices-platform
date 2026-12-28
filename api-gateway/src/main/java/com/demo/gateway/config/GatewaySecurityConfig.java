package com.demo.gateway.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

@Slf4j
@Configuration
@EnableWebFluxSecurity
@RequiredArgsConstructor
public class GatewaySecurityConfig {

    private static final String REVOKED_BEFORE_KEY_PREFIX = "auth:revoked_before:";
    private static final String REVOKED_JTI_KEY_PREFIX = "auth:revoked_jti:";
    private static final String CUSTOMER_STATUS_KEY_PREFIX = "auth:customer_status:";
    private final ReactiveStringRedisTemplate redis;

    @Value("${gateway.security.swagger-public:false}")
    private boolean swaggerPublic;

    private static final String[] PUBLIC_POST_ENDPOINTS = {
            "/api/v1/auth/register", "/api/v1/auth/forgot-password"
    };

    private static final String[] PUBLIC_PATH_PATTERNS = {
            "/fallback/**",
            "/actuator/health", "/actuator/info"
    };

    private static final String[] SWAGGER_PATH_PATTERNS = {
            "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**"
    };

    private static final String[] ADMIN_ONLY_PATH_PATTERNS = {
            "/job_schedule/**", "/actuator/**", "/api/v1/admin/**"
    };

    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(exchanges -> {
                    exchanges
                            .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                            .pathMatchers(HttpMethod.POST, PUBLIC_POST_ENDPOINTS).permitAll()
                            .pathMatchers(PUBLIC_PATH_PATTERNS).permitAll();
                    if (swaggerPublic) {
                        exchanges.pathMatchers(SWAGGER_PATH_PATTERNS).permitAll();
                    } else {
                        exchanges.pathMatchers(SWAGGER_PATH_PATTERNS).hasRole("ADMIN");
                    }
                    // Chặn thô khu vực quản trị ngay tại Gateway
                    exchanges
                            .pathMatchers(ADMIN_ONLY_PATH_PATTERNS).hasRole("ADMIN")
                            .pathMatchers("/api/v1/documents/templates/**").hasRole("ADMIN")
                            .anyExchange().authenticated();
                })
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint((exchange, ex) ->
                                writeJsonError(exchange.getResponse(), HttpStatus.UNAUTHORIZED,
                                        "Unauthorized: Invalid or missing JWT"))
                )
                .addFilterAfter(jwtRevocationFilter(), SecurityWebFiltersOrder.AUTHENTICATION)
                .exceptionHandling(ex -> ex
                        .accessDeniedHandler((exchange, denied) ->
                                writeJsonError(exchange.getResponse(), HttpStatus.FORBIDDEN,
                                        "Forbidden: Insufficient gateway role"))
                )
                .build();
    }

    private WebFilter jwtRevocationFilter() {
        return (exchange, chain) -> ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .flatMap(jwtAuth -> isTokenRevoked(jwtAuth.getToken()))
                .defaultIfEmpty(false)
                .onErrorResume(ex -> {
                    log.error("Revocation check failed in Redis, blocking request: {}", ex.getMessage());
                    return Mono.just(true);
                })
                .flatMap(revoked -> revoked
                        ? writeJsonError(exchange.getResponse(), HttpStatus.UNAUTHORIZED,
                                "Unauthorized: Session has been revoked or account locked")
                        : chain.filter(exchange));
    }

    private Mono<Boolean> isTokenRevoked(Jwt jwt) {
        String jti = jwt.getId();
        Mono<Boolean> jtiRevoked = (jti != null && !jti.isBlank())
                ? redis.hasKey(REVOKED_JTI_KEY_PREFIX + jti)
                : Mono.just(false);

        String sub = jwt.getSubject();
        if (sub == null || sub.isBlank()) {
            return jtiRevoked;
        }
        Instant issuedAt = jwt.getIssuedAt();
        Mono<Boolean> subRevoked = redis.opsForValue().get(REVOKED_BEFORE_KEY_PREFIX + sub)
                .map(value -> {
                    long revokedBefore = Long.parseLong(value);
                    long tokenIat = issuedAt != null ? issuedAt.getEpochSecond() : 0L;
                    return tokenIat <= revokedBefore;
                })
                .defaultIfEmpty(false);

        Mono<Boolean> accountBlocked = redis.opsForValue().get(CUSTOMER_STATUS_KEY_PREFIX + sub)
                .map(status -> "BANNED".equals(status)
                        || "SUSPENDED".equals(status)
                        || "PENDING_KEYCLOAK_DISABLE".equals(status))
                .defaultIfEmpty(false);

        return Mono.zip(jtiRevoked, subRevoked, accountBlocked)
                .map(tuple -> tuple.getT1() || tuple.getT2() || tuple.getT3());
    }

    private Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtAuthenticationConverter() {
        Converter<Jwt, AbstractAuthenticationToken> delegate = jwt -> {
            List<GrantedAuthority> authorities = new ArrayList<>();
            Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
            if (realmAccess != null && realmAccess.get("roles") instanceof Collection<?> roles) {
                for (Object role : roles) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
                }
            }
            String principalName = jwt.getClaimAsString("preferred_username");
            if (principalName == null || principalName.isBlank()) {
                principalName = jwt.getSubject();
            }
            return new JwtAuthenticationToken(jwt, authorities, principalName);
        };
        return new ReactiveJwtAuthenticationConverterAdapter(delegate);
    }

    private Mono<Void> writeJsonError(org.springframework.http.server.reactive.ServerHttpResponse response,
                                      HttpStatus status, String message) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] bytes = ("{\"status\":" + status.value() + ",\"error\":\"" + message + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
