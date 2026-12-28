package com.quang.business_service.document.integration;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class S3DocumentStorageAdapter implements DocumentStoragePort {

    S3Client s3Client;
    S3Presigner s3Presigner;

    @NonFinal
    @Value("${aws.s3.bucket}")
    String bucket;

    @NonFinal
    @Value("${aws.s3.sse-enabled:true}")
    boolean sseEnabled;

    @Override
    public StoredObjectInfo putBytes(String objectKey, byte[] content, String contentType) {
        String safeKey = sanitizeKey(objectKey);
        if (content == null || content.length == 0) {
            throw new Appexception(ErrorCode.FILE_EMPTY);
        }
        String sha256 = sha256Hex(content);
        try {
            PutObjectRequest.Builder builder = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(safeKey)
                    .contentType(contentType)
                    .metadata(Map.of("sha256", sha256));
            if (sseEnabled) {
                builder.serverSideEncryption(ServerSideEncryption.AES256);
            }
            PutObjectResponse putResp = s3Client.putObject(builder.build(), RequestBody.fromBytes(content));
            String versionId = normalizeVersionId(putResp != null ? putResp.versionId() : null);
            log.info("[LưuTrữS3] Đã tải lên thành công bucket={}, key={}, versionId={}, kíchThước={}, sha256={}",
                    bucket, safeKey, versionId, content.length, sha256);
            return StoredObjectInfo.builder()
                    .bucket(bucket)
                    .objectKey(safeKey)
                    .versionId(versionId)
                    .checksumSha256(sha256)
                    .sizeBytes(content.length)
                    .contentType(contentType)
                    .build();
        } catch (Exception ex) {
            log.error("[LưuTrữS3] Tải lên thất bại key={}: {}", safeKey, ex.getMessage());
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        }
    }

    @Override
    public byte[] getBytes(String objectKey) {
        return getBytes(objectKey, null);
    }

    @Override
    public byte[] getBytes(String objectKey, String versionId) {
        String safeKey = sanitizeKey(objectKey);
        String cleanVersion = normalizeVersionId(versionId);
        GetObjectRequest.Builder req = GetObjectRequest.builder().bucket(bucket).key(safeKey);
        if (cleanVersion != null) {
            req.versionId(cleanVersion);
        }
        try (ResponseInputStream<GetObjectResponse> stream = s3Client.getObject(req.build())) {
            return stream.readAllBytes();
        } catch (Exception ex) {
            log.error("[LưuTrữS3] Tải xuống thất bại key={}, versionId={}: {}", safeKey, cleanVersion, ex.getMessage());
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        }
    }

    @Override
    public String getCurrentVersionId(String objectKey) {
        String safeKey = sanitizeKey(objectKey);
        try {
            HeadObjectResponse head = s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(safeKey).build());
            return normalizeVersionId(head != null ? head.versionId() : null);
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return null;
            }
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        } catch (Exception ex) {
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        }
    }

    private String normalizeVersionId(String raw) {
        if (raw == null || raw.isBlank() || "null".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        return raw.trim();
    }

    @Override
    public boolean exists(String objectKey) {
        String safeKey = sanitizeKey(objectKey);
        try {
            s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(safeKey).build());
            return true;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            log.error("[LưuTrữS3] Kiểm tra tồn tại (HeadObject) thất bại key={}, mãLỗi={}", safeKey, ex.statusCode());
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        } catch (Exception ex) {
            log.error("[LưuTrữS3] Lỗi khi kiểm tra tồn tại key={}: {}", safeKey, ex.getMessage());
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        }
    }

    @Override
    public void delete(String objectKey) {
        String safeKey = sanitizeKey(objectKey);
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(safeKey).build());
            log.info("[LưuTrữS3] Đã xóa file trên S3 bucket={}, key={}", bucket, safeKey);
        } catch (Exception ex) {
            log.error("[LưuTrữS3] Xóa file trên S3 thất bại key={}: {}", safeKey, ex.getMessage());
            throw new Appexception(ErrorCode.DOC_STORAGE_ERROR);
        }
    }

    @Override
    public URL generatePresignedDownloadUrl(String objectKey, String downloadFileName, Duration ttl) {
        String safeKey = sanitizeKey(objectKey);
        String safeFileName = (downloadFileName == null || downloadFileName.isBlank())
                ? "document"
                : downloadFileName.replaceAll("[^a-zA-Z0-9._-]", "_");

        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(bucket)
                .key(safeKey)
                .responseContentDisposition("attachment; filename=\"" + safeFileName + "\"")
                .build();

        GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                .signatureDuration(ttl)
                .getObjectRequest(getObjectRequest)
                .build();

        return s3Presigner.presignGetObject(presignRequest).url();
    }

    @Override
    public String getBucketName() {
        return bucket;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private String sanitizeKey(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        String normalized = objectKey.trim();
        if (normalized.contains("..") || normalized.startsWith("/") || normalized.contains("\\")) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        return normalized;
    }
}
