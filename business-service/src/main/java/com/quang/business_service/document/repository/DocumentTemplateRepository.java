package com.quang.business_service.document.repository;

import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.enums.VersionStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DocumentTemplateRepository extends JpaRepository<DocumentTemplate, Long> {
    Optional<DocumentTemplate> findTopByDocTypeCodeOrderByVersionNoDesc(String docTypeCode);

    Optional<DocumentTemplate> findFirstByDocTypeCodeAndStatusOrderByVersionNoDesc(String docTypeCode, VersionStatus status);

    List<DocumentTemplate> findByDocTypeCodeAndStatus(String docTypeCode, VersionStatus status);
}
