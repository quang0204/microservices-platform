package com.quang.identity_service.configuration;

import com.quang.common.security.JwtAuthenticationEntryPoint;
import com.quang.common.security.KeycloakJwtAuthenticationConverter;
import com.quang.common.security.RedisJwtSecurityFilter;
import com.quang.identity_service.service.AccountStatusService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] SWAGGER_ENDPOINTS = {
            "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**"
    };
    private static final String[] INTERNAL_ENDPOINTS = {"/internal/**"};
    private final String[] publicEndpoints = {
            "/api/v1/auth/register", "/api/v1/auth/forgot-password"
    };

    private final JwtDecoder jwtDecoder;
    private final GatewayInternalAuthFilter gatewayInternalAuthFilter;
    private final StringRedisTemplate redis;
    private final AccountStatusService accountStatusService;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity httpSecurity) {
        httpSecurity.cors(cors -> cors.configurationSource(corsConfigurationSource()));
        httpSecurity.authorizeHttpRequests(requests -> requests
                .requestMatchers(HttpMethod.POST, publicEndpoints).permitAll()
                .requestMatchers(SWAGGER_ENDPOINTS).permitAll()
                .requestMatchers(INTERNAL_ENDPOINTS).permitAll()
                .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                .anyRequest().authenticated());
        httpSecurity.csrf(AbstractHttpConfigurer::disable);
        httpSecurity.addFilterBefore(gatewayInternalAuthFilter, BearerTokenAuthenticationFilter.class);
        httpSecurity.oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.decoder(jwtDecoder)
                        .jwtAuthenticationConverter(KeycloakJwtAuthenticationConverter.toConverter()))
                .authenticationEntryPoint(new JwtAuthenticationEntryPoint()));
        httpSecurity.addFilterAfter(
                new RedisJwtSecurityFilter(redis, accountStatusService::isAccountBlocked),
                BearerTokenAuthenticationFilter.class);

        return httpSecurity.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOriginPatterns(List.of("*"));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    // Tắt servlet auto-registration để GatewayInternalAuthFilter chỉ chạy 1 lần bên trong SecurityFilterChain (sau CorsFilter)
    @Bean
    FilterRegistrationBean<GatewayInternalAuthFilter> gatewayInternalAuthFilterRegistration(GatewayInternalAuthFilter filter) {
        FilterRegistrationBean<GatewayInternalAuthFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }
}
