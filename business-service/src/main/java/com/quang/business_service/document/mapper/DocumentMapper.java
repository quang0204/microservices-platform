package com.quang.business_service.document.mapper;

import com.quang.business_service.document.dto.response.DocumentDownloadResponse;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.ArtifactType;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.time.Instant;

@Mapper(componentModel = "spring")
public interface DocumentMapper {

    @Mapping(target = "documentId", source = "id")
    GenerateDocumentResponse toDocumentResponse(GeneratedDocument doc);

    default DocumentDownloadResponse toDownloadResponse(
            GeneratedDocument doc,
            ArtifactType format,
            String presignedUrl,
            Instant expiresAt) {
        boolean isDocx = format == ArtifactType.DOCX;
        return DocumentDownloadResponse.builder()
                .documentId(doc.getId())
                .documentNo(doc.getDocumentNo())
                .format(format)
                .presignedUrl(presignedUrl)
                .checksumSha256(isDocx ? doc.getDocxChecksumSha256() : doc.getPdfChecksumSha256())
                .fileSize(isDocx ? doc.getDocxFileSize() : doc.getPdfFileSize())
                .pageCount(isDocx ? null : doc.getPdfPageCount())
                .expiresAt(expiresAt)
                .build();
    }

    @Mapping(target = "code", source = "docTypeCode")
    @Mapping(target = "placeholdersOrSections", source = "placeholders")
    TemplateArtifactSummaryResponse toSummary(DocumentTemplate template);
}
