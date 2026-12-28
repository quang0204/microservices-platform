package com.quang.business_service.document.dto.response;

import com.quang.business_service.document.enums.ArtifactType;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class DocumentDownloadResponse {
    String documentId;
    String documentNo;
    ArtifactType format;
    String presignedUrl;
    String checksumSha256;
    Long fileSize;
    Integer pageCount;
    Instant expiresAt;
}
