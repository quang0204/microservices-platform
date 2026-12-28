package com.quang.business_service.document.integration;

import java.net.URL;
import java.time.Duration;

// Abstraction lưu trữ Object Storage (tách khỏi AWS S3 SDK để dễ đổi sang MinIO/S3-compatible)
public interface DocumentStoragePort {
    StoredObjectInfo putBytes(String objectKey, byte[] content, String contentType);

    byte[] getBytes(String objectKey);

    default byte[] getBytes(String objectKey, String versionId) {
        return getBytes(objectKey);
    }

    default String getCurrentVersionId(String objectKey) {
        return null;
    }

    boolean exists(String objectKey);

    void delete(String objectKey);

    URL generatePresignedDownloadUrl(String objectKey, String downloadFileName, Duration ttl);

    String getBucketName();
}
