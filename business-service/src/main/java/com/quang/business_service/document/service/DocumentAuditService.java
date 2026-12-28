package com.quang.business_service.document.service;

import com.quang.business_service.document.entity.DocumentAuditLog;
import com.quang.business_service.document.repository.DocumentAuditLogRepository;
import com.quang.common.security.JwtUserContext;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

// Ghi nhận audit log bất biến (append-only) cho mọi thao tác nhạy cảm mà không log dữ liệu tài chính nhạy cảm
@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DocumentAuditService {

    DocumentAuditLogRepository auditLogRepository;

    public void record(String action, String targetType, String targetId, Map<String, Object> safeDetail) {
        saveLog(JwtUserContext.currentSub(), JwtUserContext.currentUsername(), action, targetType, targetId, safeDetail);
    }

    public void recordSystem(String action, String targetType, String targetId, Map<String, Object> safeDetail) {
        saveLog("SYSTEM", "SYSTEM", action, targetType, targetId, safeDetail);
    }

    private void saveLog(String actorId, String actorUsername, String action, String targetType, String targetId, Map<String, Object> safeDetail) {
        auditLogRepository.save(DocumentAuditLog.builder()
                .correlationId(MDC.get("traceId"))
                .actorId(actorId)
                .actorUsername(actorUsername)
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .detail(safeDetail)
                .createdAt(LocalDateTime.now())
                .build());
    }
}
