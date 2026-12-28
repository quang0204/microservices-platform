package com.quang.business_service.document.service;

import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.engine.*;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.enums.VersionStatus;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import com.quang.common.security.JwtUserContext;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class TemplateManagementService {

    static final String DOCX_MIME_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    DocumentTemplateRepository templateRepository;
    DocumentStoragePort storagePort;
    DocxSecurityValidator docxSecurityValidator;
    DocxPlaceholderExtractor placeholderExtractor;
    SafeRuleEvaluator safeRuleEvaluator;
    RuleEngineRegistry ruleEngineRegistry;
    DocumentMapper documentMapper;

    @Transactional
    public TemplateArtifactSummaryResponse uploadTemplate(
            String docTypeCode,
            String name,
            String description,
            boolean requiresApproval,
            String ruleKey,
            byte[] content,
            String originalFileName) {
        return uploadTemplate(docTypeCode, name, description, requiresApproval, ruleKey, null, content, originalFileName);
    }

    // Upload phiên bản mẫu DOCX mới (luôn tạo DRAFT theo version mới, không ghi đè bản cũ)
    @Transactional
    public TemplateArtifactSummaryResponse uploadTemplate(
            String docTypeCode,
            String name,
            String description,
            boolean requiresApproval,
            String ruleKey,
            Map<String, Object> ruleConfig,
            byte[] content,
            String originalFileName) {
        docxSecurityValidator.validate(content, originalFileName);
        List<String> placeholders = placeholderExtractor.extract(content);

        String normalizedRuleKey = ruleKey != null && !ruleKey.isBlank() ? ruleKey.trim() : null;
        validateRuleBindingAndConfig(normalizedRuleKey, ruleConfig);

        String normalizedCode = normalizeCode(docTypeCode);
        int nextVersion = templateRepository.findTopByDocTypeCodeOrderByVersionNoDesc(normalizedCode)
                .map(v -> v.getVersionNo() + 1)
                .orElse(1);

        String objectKey = String.format("templates/%s/v%d/%s.docx", normalizedCode, nextVersion, UUID.randomUUID());
        StoredObjectInfo stored = storagePort.putBytes(objectKey, content, DOCX_MIME_TYPE);

        DocumentTemplate saved = templateRepository.save(DocumentTemplate.builder()
                .docTypeCode(normalizedCode)
                .name(name != null && !name.isBlank() ? name.trim() : normalizedCode)
                .description(description)
                .versionNo(nextVersion)
                .status(VersionStatus.DRAFT)
                .requiresApproval(requiresApproval)
                .ruleKey(normalizedRuleKey)
                .ruleConfig(ruleConfig)
                .s3Bucket(stored.getBucket())
                .s3Key(stored.getObjectKey())
                .originalFileName(originalFileName)
                .fileSize(stored.getSizeBytes())
                .checksumSha256(stored.getChecksumSha256())
                .placeholders(placeholders)
                .createdBy(JwtUserContext.currentSub())
                .build());

        log.info("[QuảnLýMẫu] Đã tạo phiên bản mẫu mới id={}, loại={}, phiênBản=v{}", saved.getId(), normalizedCode, nextVersion);
        return documentMapper.toSummary(saved);
    }

    @Transactional
    public TemplateArtifactSummaryResponse publishTemplate(Long templateId) {
        DocumentTemplate target = templateRepository.findById(templateId)
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_TEMPLATE_NOT_FOUND));
        if (target.getStatus() != VersionStatus.DRAFT) {
            throw new Appexception(ErrorCode.DOC_TEMPLATE_IMMUTABLE);
        }
        // Kiểm tra toàn bộ ruleKey, schema, mappings, formatting, clauses & rule conflict trước khi publish
        validateRuleBindingAndConfig(target.getRuleKey(), target.getRuleConfig());

        for (DocumentTemplate old : templateRepository.findByDocTypeCodeAndStatus(
                target.getDocTypeCode(), VersionStatus.PUBLISHED)) {
            old.setStatus(VersionStatus.ARCHIVED);
            templateRepository.save(old);
        }
        target.setStatus(VersionStatus.PUBLISHED);
        target.setPublishedBy(JwtUserContext.currentSub());
        target.setPublishedAt(LocalDateTime.now());
        return documentMapper.toSummary(templateRepository.save(target));
    }

    private void validateRuleBindingAndConfig(String ruleKey, Map<String, Object> ruleConfig) {
        if (ruleKey != null) {
            ruleEngineRegistry.resolve(ruleKey);
        }
        if (DeclarativeRuleEvaluator.KEY.equals(ruleKey)) {
            if (ruleConfig == null || ruleConfig.isEmpty() || !(ruleConfig.get("dataSchema") instanceof Map<?, ?>)) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
        }
        safeRuleEvaluator.validateTemplateConfig(ruleConfig);
    }

    private String normalizeCode(String raw) {
        return raw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_-]", "_");
    }
}
