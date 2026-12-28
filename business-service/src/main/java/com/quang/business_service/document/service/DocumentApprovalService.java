package com.quang.business_service.document.service;

import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.engine.DocumentStateMachine;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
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
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class DocumentApprovalService {

    GeneratedDocumentRepository documentRepository;
    DocumentStateMachine stateMachine;
    DocumentAuditService auditService;
    DocumentMapper documentMapper;

    // Checker phê duyệt tài liệu (bắt buộc Maker != Checker)
    @Transactional
    public GenerateDocumentResponse approve(String documentId, String comment) {
        GeneratedDocument doc = loadDocument(documentId);
        stateMachine.assertBusinessTransition(doc.getBusinessStatus(), DocumentBusinessStatus.APPROVED);

        String checkerSub = JwtUserContext.currentSub();
        String checkerUsername = JwtUserContext.currentUsername();
        if (checkerSub.equals(doc.getCreatedById())) {
            throw new Appexception(ErrorCode.DOC_APPROVAL_SELF_FORBIDDEN);
        }

        doc.setBusinessStatus(DocumentBusinessStatus.APPROVED);
        doc.setApprovedById(checkerSub);
        doc.setApprovedByUsername(checkerUsername);
        doc.setApprovalComment(comment);
        doc.setApprovedAt(LocalDateTime.now());
        documentRepository.save(doc);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("documentNo", doc.getDocumentNo());
        if (comment != null && !comment.isBlank()) detail.put("comment", comment.trim());
        auditService.record("DOCUMENT_APPROVED", "DOCUMENT", doc.getId(), detail);
        log.info("[PhêDuyệt] Đã phê duyệt tài liệu documentId={} bởi checker={}", doc.getId(), checkerSub);
        return documentMapper.toDocumentResponse(doc);
    }

    // Checker từ chối tài liệu (bắt buộc nhập lý do)
    @Transactional
    public GenerateDocumentResponse reject(String documentId, String comment) {
        GeneratedDocument doc = loadDocument(documentId);
        stateMachine.assertBusinessTransition(doc.getBusinessStatus(), DocumentBusinessStatus.REJECTED);

        String checkerSub = JwtUserContext.currentSub();
        String checkerUsername = JwtUserContext.currentUsername();
        if (checkerSub.equals(doc.getCreatedById())) {
            throw new Appexception(ErrorCode.DOC_APPROVAL_SELF_FORBIDDEN);
        }
        if (comment == null || comment.isBlank()) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }

        String trimmed = comment.trim();
        doc.setBusinessStatus(DocumentBusinessStatus.REJECTED);
        doc.setApprovedById(checkerSub);
        doc.setApprovedByUsername(checkerUsername);
        doc.setApprovalComment(trimmed);
        doc.setApprovedAt(LocalDateTime.now());
        doc.setErrorMessage(trimmed);
        documentRepository.save(doc);

        auditService.record("DOCUMENT_REJECTED", "DOCUMENT", doc.getId(), Map.of(
                "documentNo", doc.getDocumentNo(),
                "reason", trimmed
        ));
        log.info("[PhêDuyệt] Đã từ chối tài liệu documentId={} bởi checker={}", doc.getId(), checkerSub);
        return documentMapper.toDocumentResponse(doc);
    }

    // Phát hành tài liệu (APPROVED -> RELEASED) để khách hàng được phép tải xuống
    @Transactional
    public GenerateDocumentResponse release(String documentId) {
        GeneratedDocument doc = loadDocument(documentId);
        stateMachine.assertBusinessTransition(doc.getBusinessStatus(), DocumentBusinessStatus.RELEASED);

        String actorSub = JwtUserContext.currentSub();
        doc.setBusinessStatus(DocumentBusinessStatus.RELEASED);
        doc.setReleasedById(actorSub);
        doc.setReleasedAt(LocalDateTime.now());
        documentRepository.save(doc);

        auditService.record("DOCUMENT_RELEASED", "DOCUMENT", doc.getId(), Map.of("documentNo", doc.getDocumentNo()));
        log.info("[PhêDuyệt] Đã phát hành tài liệu documentId={} bởi actor={}", doc.getId(), actorSub);
        return documentMapper.toDocumentResponse(doc);
    }

    private GeneratedDocument loadDocument(String documentId) {
        return documentRepository.findById(documentId)
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));
    }
}
