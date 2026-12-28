package com.quang.business_service.config;

import com.quang.common.security.JwtUserContext;
import org.springframework.data.domain.AuditorAware;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;

// Lấy sub từ JWT làm createdById/updatedById cho bảng trong business_db (không cần truy vấn sang DB của identity-service)
@Component("businessAuditAware")
public class BusinessAuditAware implements AuditorAware<String> {

    @Override
    public Optional<String> getCurrentAuditor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return Optional.empty();
        }
        try {
            return Optional.of(JwtUserContext.currentSub());
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
