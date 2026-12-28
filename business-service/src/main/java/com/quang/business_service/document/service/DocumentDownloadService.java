package com.quang.business_service.document.service;

import com.quang.business_service.document.dto.response.DocumentDownloadResponse;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.ArtifactType;
import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import com.quang.common.security.JwtUserContext;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.stereotype.Service;

import java.net.URL;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DocumentDownloadService {

    static final Duration PRESIGNED_URL_TTL = Duration.ofMinutes(3);

    GeneratedDocumentRepository documentRepository;
    DocumentStoragePort storagePort;
    DocumentAuditService auditService;
    DocumentMapper documentMapper;

    // Cấp Presigned URL ngắn hạn cho file đã lưu trên S3 (không bao giờ tự sinh lại tài liệu đã phát hành)
    public DocumentDownloadResponse getDownloadUrl(String documentId, ArtifactType format) {
        GeneratedDocument doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));

        boolean isStaff = JwtUserContext.hasRole("ADMIN")
                || JwtUserContext.hasRole("MAKER")
                || JwtUserContext.hasRole("CHECKER");
        if (!isStaff && !JwtUserContext.isCurrentUserId(doc.getOwnerUserId())) {
            throw new Appexception(ErrorCode.UNAUTHORIZED);
        }
        if (!isStaff && doc.getBusinessStatus() != DocumentBusinessStatus.RELEASED) {
            throw new Appexception(ErrorCode.DOC_NOT_RELEASED);
        }

        ArtifactType targetFormat = format != null ? format : ArtifactType.PDF;
        String s3Key = targetFormat == ArtifactType.DOCX ? doc.getDocxS3Key() : doc.getPdfS3Key();
        if (s3Key == null || s3Key.isBlank()) {
            throw new Appexception(ErrorCode.DOC_ARTIFACT_NOT_FOUND);
        }

        String ext = targetFormat == ArtifactType.DOCX ? ".docx" : ".pdf";
        URL url = storagePort.generatePresignedDownloadUrl(s3Key, doc.getDocumentNo() + ext, PRESIGNED_URL_TTL);

        auditService.record("DOCUMENT_DOWNLOADED", "DOCUMENT", doc.getId(), Map.of(
                "documentNo", doc.getDocumentNo(),
                "format", targetFormat.name()
        ));

        return documentMapper.toDownloadResponse(doc, targetFormat, url.toString(), Instant.now().plus(PRESIGNED_URL_TTL));
    }
}
