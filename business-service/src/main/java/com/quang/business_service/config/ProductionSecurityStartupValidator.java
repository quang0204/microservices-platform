package com.quang.business_service.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

// Fail-fast khi khởi động ở profile production nếu thiếu bảo mật bắt buộc (không ghi secret vào log/exception)
@Component
@RequiredArgsConstructor
public class ProductionSecurityStartupValidator {

    public static final int MIN_SECRET_LENGTH = 32;

    private final Environment environment;

    @Value("${gateway.trust-enforced:false}")
    private boolean gatewayTrustEnforced;

    @Value("${gateway.internal-secret:}")
    private String gatewayInternalSecret;

    @Value("${security.cors.allowed-origins:http://localhost:3000}")
    private List<String> allowedOrigins;

    @PostConstruct
    public void validate() {
        boolean isProd = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
        if (!isProd) {
            return;
        }
        validateProductionSecurity(gatewayTrustEnforced, gatewayInternalSecret, allowedOrigins);
    }

    public static void validateProductionSecurity(
            boolean trustEnforced, String internalSecret, List<String> corsAllowedOrigins) {
        if (!trustEnforced) {
            throw new IllegalStateException("Production security violation: gateway.trust-enforced must be true");
        }
        if (internalSecret == null || internalSecret.trim().length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException(
                    "Production security violation: GATEWAY_INTERNAL_SECRET must be at least " + MIN_SECRET_LENGTH + " characters");
        }
        if (corsAllowedOrigins == null || corsAllowedOrigins.isEmpty()
                || corsAllowedOrigins.stream().anyMatch(o -> o == null || o.trim().equals("*"))) {
            throw new IllegalStateException(
                    "Production security violation: security.cors.allowed-origins must not contain wildcard '*'");
        }
    }
}
