package com.quang.business_service.document.integration;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class StoredObjectInfo {
    String bucket;
    String objectKey;
    String versionId;
    String checksumSha256;
    long sizeBytes;
    String contentType;
}
