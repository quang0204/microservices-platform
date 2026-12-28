package com.quang.business_service.document.repository;

import com.quang.business_service.document.entity.DocumentAuditLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentAuditLogRepository extends JpaRepository<DocumentAuditLog, Long> {
}
