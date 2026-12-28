package com.demo.gateway.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

// Fail-fast cho API Gateway ở profile production nếu thiếu GATEWAY_INTERNAL_SECRET hoặc để mở Swagger public
@Component
@RequiredArgsConstructor
public class GatewayProductionStartupValidator {

    public static final int MIN_SECRET_LENGTH = 32;

    private final Environment environment;

    @Value("${GATEWAY_INTERNAL_SECRET:}")
    private String gatewayInternalSecret;

    @Value("${gateway.security.swagger-public:false}")
    private boolean swaggerPublic;

    @Value("${GATEWAY_CORS_ALLOWED_ORIGINS:}")
    private String corsAllowedOrigins;

    @Value("${gateway.services.identity-uri:}")
    private String identityServiceUri;

    @Value("${gateway.services.business-uri:}")
    private String businessServiceUri;

    @PostConstruct
    public void validate() {
        boolean isProd = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
        if (!isProd) {
            return;
        }
        validateProductionConfig(gatewayInternalSecret, swaggerPublic, corsAllowedOrigins, identityServiceUri, businessServiceUri);
    }

    public static void validateProductionConfig(String internalSecret, boolean isSwaggerPublic) {
        validateProductionConfig(internalSecret, isSwaggerPublic, "https://app.bank.local",
                "http://identity-service:8080", "http://business-service:8082");
    }

    public static void validateProductionConfig(String internalSecret, boolean isSwaggerPublic, String allowedOrigins) {
        validateProductionConfig(internalSecret, isSwaggerPublic, allowedOrigins,
                "http://identity-service:8080", "http://business-service:8082");
    }

    public static void validateProductionConfig(
            String internalSecret,
            boolean isSwaggerPublic,
            String allowedOrigins,
            String identityUri,
            String businessUri) {
        if (internalSecret == null || internalSecret.trim().length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "Gateway production violation: GATEWAY_INTERNAL_SECRET must be at least " + MIN_SECRET_LENGTH + " characters");
        }
        if (isSwaggerPublic) {
            throw new IllegalStateException(
                    "Gateway production violation: gateway.security.swagger-public must be false in production");
        }
        if (allowedOrigins == null || allowedOrigins.isBlank() || allowedOrigins.contains("*")) {
            throw new IllegalStateException(
                    "Gateway production violation: GATEWAY_CORS_ALLOWED_ORIGINS must be explicit (no wildcard '*') in production");
        }
        rejectLocalhost("IDENTITY_SERVICE_URI", identityUri);
        rejectLocalhost("BUSINESS_SERVICE_URI", businessUri);
    }

    private static void rejectLocalhost(String name, String uri) {
        if (uri == null || uri.isBlank() || uri.contains("localhost") || uri.contains("127.0.0.1")) {
            throw new IllegalStateException(
                    "Gateway production violation: " + name + " must not be blank or point to localhost in production");
        }
    }
}
