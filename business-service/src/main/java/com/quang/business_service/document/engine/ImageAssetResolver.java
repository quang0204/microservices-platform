package com.quang.business_service.document.engine;

import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

// Bộ resolve, kiểm tra bảo mật/nội dung, tính kích thước giữ tỷ lệ và đóng băng snapshot bất biến cho dynamic image assets.
// Không lưu binary ảnh vào MySQL; chỉ lưu metadata + SHA-256 trong snapshot_payload_json để retry luôn tải đúng bản gốc.
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class ImageAssetResolver {

    public static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;       // 2 MB
    public static final int MAX_DIMENSION_PX = 4096;                 // 4096 x 4096
    public static final long MAX_TOTAL_PIXELS = 16_777_216L;         // 16 MP
    public static final int MAX_IMAGES_PER_DOCUMENT = 10;

    static final Set<String> ALLOWED_ASSET_TYPES = Set.of("LOGO", "SIGNATURE", "COMPANY_SEAL", "IMAGE");
    static final Pattern SAFE_SEGMENT = Pattern.compile("^[a-zA-Z0-9._-]+$");
    static final Pattern SAFE_ASSET_ID = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");
    static final Pattern SAFE_PLACEHOLDER = Pattern.compile("^[a-zA-Z0-9_]+$");

    DocumentStoragePort storagePort;

    // Bước resolve lần đầu: validate reference & quyền -> tải S3 -> validate ảnh (ImageReader anti-bomb) -> tính kích thước -> trả ảnh + metadata snapshot
    @SuppressWarnings("unchecked")
    public ResolvedAssets resolveForFirstAttempt(
            GeneratedDocument doc,
            DocumentTemplate template,
            Map<String, Object> businessData) {
        Map<String, Object> ruleConfig = template.getRuleConfig();
        if (ruleConfig == null || !(ruleConfig.get("imageAssets") instanceof Map<?, ?> rawSpecs) || rawSpecs.isEmpty()) {
            return ResolvedAssets.empty();
        }
        if (rawSpecs.size() > MAX_IMAGES_PER_DOCUMENT) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }

        Map<String, DocumentModel.ImageAsset> images = new LinkedHashMap<>();
        Map<String, Map<String, Object>> snapshots = new LinkedHashMap<>();

        for (Map.Entry<?, ?> entry : rawSpecs.entrySet()) {
            String placeholder = String.valueOf(entry.getKey()).trim();
            if (!SAFE_PLACEHOLDER.matcher(placeholder).matches() || !(entry.getValue() instanceof Map<?, ?> spec)) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }

            String assetType = normalizeAssetType(spec.get("assetType"));
            boolean required = Boolean.TRUE.equals(spec.get("required"));
            int maxWidthPx = parseInt(spec.get("maxWidthPx"), 0);
            int maxHeightPx = parseInt(spec.get("maxHeightPx"), 0);
            String expectedContentType = spec.get("contentType") != null ? spec.get("contentType").toString().trim() : null;

            ResolvedReference ref = resolveTrustedReference(doc, spec, assetType, businessData);
            if (ref == null) {
                if (required) {
                    throw new Appexception(ErrorCode.DOC_ARTIFACT_NOT_FOUND);
                }
                continue;
            }

            String versionId = storagePort.getCurrentVersionId(ref.objectKey());
            byte[] bytes = fetchRequiredBytes(ref.objectKey(), versionId);
            ValidatedImage validated = validateAndDecodeImage(bytes, expectedContentType);
            int[] targetDim = computeTargetDimensions(validated.widthPx(), validated.heightPx(), maxWidthPx, maxHeightPx);
            String sha256 = S3DocumentStorageAdapter.sha256Hex(bytes);

            images.put(placeholder, DocumentModel.ImageAsset.builder()
                    .bytes(bytes)
                    .format(validated.format())
                    .widthPx(targetDim[0])
                    .heightPx(targetDim[1])
                    .build());

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("placeholder", placeholder);
            meta.put("assetType", assetType);
            meta.put("assetId", ref.assetId());
            meta.put("objectKey", ref.objectKey());
            if (versionId != null) {
                meta.put("versionId", versionId);
            }
            meta.put("checksumSha256", sha256);
            meta.put("contentType", validated.contentType());
            meta.put("format", validated.format());
            meta.put("sizeBytes", bytes.length);
            meta.put("widthPx", validated.widthPx());
            meta.put("heightPx", validated.heightPx());
            meta.put("targetWidthPx", targetDim[0]);
            meta.put("targetHeightPx", targetDim[1]);
            snapshots.put(placeholder, meta);
        }

        return new ResolvedAssets(Collections.unmodifiableMap(images), Collections.unmodifiableMap(snapshots));
    }

    // Bước retry: đọc metadata ảnh đã đóng băng từ snapshotPayload -> tải đúng objectKey -> xác minh SHA-256 tuyệt đối
    @SuppressWarnings("unchecked")
    public Map<String, DocumentModel.ImageAsset> loadFromFrozenSnapshot(Map<String, Object> snapshotPayload) {
        if (snapshotPayload == null || !(snapshotPayload.get("assets") instanceof Map<?, ?> assetsMap) || assetsMap.isEmpty()) {
            return Map.of();
        }
        if (assetsMap.size() > MAX_IMAGES_PER_DOCUMENT) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }

        Map<String, DocumentModel.ImageAsset> images = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : assetsMap.entrySet()) {
            String placeholder = String.valueOf(entry.getKey()).trim();
            if (!(entry.getValue() instanceof Map<?, ?> meta)) continue;

            String objectKey = meta.get("objectKey") != null ? meta.get("objectKey").toString().trim() : null;
            String versionId = meta.get("versionId") != null ? meta.get("versionId").toString().trim() : null;
            String expectedSha = meta.get("checksumSha256") != null ? meta.get("checksumSha256").toString().trim() : null;
            String expectedContentType = meta.get("contentType") != null ? meta.get("contentType").toString().trim() : null;
            String assetType = normalizeAssetType(meta.get("assetType"));
            int targetWidth = parseInt(meta.get("targetWidthPx"), 0);
            int targetHeight = parseInt(meta.get("targetHeightPx"), 0);

            // Vẫn kiểm tra lại cấu trúc segment để chống mọi dữ liệu snapshot bị can thiệp
            validateObjectKeyForAssetType(objectKey, assetType, null);

            byte[] bytes = fetchRequiredBytes(objectKey, versionId);
            String actualSha = S3DocumentStorageAdapter.sha256Hex(bytes);
            if (expectedSha == null || !expectedSha.equalsIgnoreCase(actualSha)) {
                log.error("[ImageAsset] Sai lệch SHA-256 khi tải lại asset snapshot placeholder={}, key={}", placeholder, objectKey);
                throw new Appexception(ErrorCode.DOC_CHECKSUM_MISMATCH);
            }

            ValidatedImage validated = validateAndDecodeImage(bytes, expectedContentType);
            images.put(placeholder, DocumentModel.ImageAsset.builder()
                    .bytes(bytes)
                    .format(validated.format())
                    .widthPx(targetWidth > 0 ? targetWidth : validated.widthPx())
                    .heightPx(targetHeight > 0 ? targetHeight : validated.heightPx())
                    .build());
        }
        return Collections.unmodifiableMap(images);
    }

    // Validate cấu hình imageAssets trước khi publish template (được SafeRuleEvaluator gọi)
    public static void validateImageAssetsConfig(Object rawAssetsObj) {
        if (rawAssetsObj == null) return;
        if (!(rawAssetsObj instanceof Map<?, ?> rawMap) || rawMap.size() > MAX_IMAGES_PER_DOCUMENT) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            String placeholder = entry.getKey() != null ? entry.getKey().toString().trim() : "";
            if (!SAFE_PLACEHOLDER.matcher(placeholder).matches() || !(entry.getValue() instanceof Map<?, ?> spec)) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            String assetType = normalizeAssetType(spec.get("assetType"));
            boolean hasS3Key = spec.get("s3Key") != null && !spec.get("s3Key").toString().isBlank();
            boolean hasSourceField = spec.get("sourceField") != null && !spec.get("sourceField").toString().isBlank();
            if (!hasS3Key && !hasSourceField) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
            if (hasS3Key) {
                validateObjectKeyForAssetType(spec.get("s3Key").toString().trim(), assetType, null);
            }
            if (hasSourceField) {
                String sourceField = spec.get("sourceField").toString().trim();
                if (!sourceField.matches("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*$")) {
                    throw new Appexception(ErrorCode.VALIDATION_ERROR);
                }
                // LOGO và COMPANY_SEAL không cho phép client tự chọn tùy ý trừ khi admin khai báo whitelist allowedAssetIds
                if (("LOGO".equals(assetType) || "COMPANY_SEAL".equals(assetType))
                        && !(spec.get("allowedAssetIds") instanceof Collection<?> allowed && !allowed.isEmpty())) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }
            }
            if (spec.get("allowedAssetIds") instanceof Collection<?> allowed) {
                for (Object id : allowed) {
                    if (id == null || !SAFE_ASSET_ID.matcher(id.toString().trim()).matches()) {
                        throw new Appexception(ErrorCode.VALIDATION_ERROR);
                    }
                }
            }
            int maxW = parseInt(spec.get("maxWidthPx"), 0);
            int maxH = parseInt(spec.get("maxHeightPx"), 0);
            if (maxW < 0 || maxH < 0 || maxW > MAX_DIMENSION_PX || maxH > MAX_DIMENSION_PX) {
                throw new Appexception(ErrorCode.VALIDATION_ERROR);
            }
        }
    }

    // Phân biệt Template Asset (s3Key cố định) và Request Asset (assetId được ánh xạ vào phạm vi ownerUserId đã xác thực)
    private ResolvedReference resolveTrustedReference(
            GeneratedDocument doc,
            Map<?, ?> spec,
            String assetType,
            Map<String, Object> businessData) {
        if (spec.get("s3Key") != null && !spec.get("s3Key").toString().isBlank()) {
            String key = spec.get("s3Key").toString().trim();
            validateObjectKeyForAssetType(key, assetType, null);
            return new ResolvedReference(key, key);
        }

        if (spec.get("sourceField") != null && !spec.get("sourceField").toString().isBlank()) {
            String sourceField = spec.get("sourceField").toString().trim();
            Object rawVal = GenericDocumentDataResolver.resolvePath(businessData, sourceField);
            if (rawVal == null || rawVal.toString().isBlank()) {
                return null;
            }
            String assetId = rawVal.toString().trim();
            // Request Asset KHÔNG được chứa URL, slash, dot-dot hay arbitrary object key — chỉ chấp nhận asset identifier an toàn
            if (!SAFE_ASSET_ID.matcher(assetId).matches()) {
                throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
            }

            if (spec.get("allowedAssetIds") instanceof Collection<?> allowed && !allowed.isEmpty()) {
                boolean permitted = allowed.stream()
                        .filter(Objects::nonNull)
                        .anyMatch(a -> a.toString().trim().equals(assetId));
                if (!permitted) {
                    throw new Appexception(ErrorCode.UNAUTHORIZED);
                }
            }

            String ext = spec.get("extension") != null && "jpg".equalsIgnoreCase(spec.get("extension").toString().trim())
                    ? "jpg"
                    : "png";
            String scope = spec.get("scope") != null ? spec.get("scope").toString().trim().toUpperCase(Locale.ROOT) : "OWNER";
            String ownerUserId = doc.getOwnerUserId() != null ? doc.getOwnerUserId().trim() : "";

            String resolvedKey = switch (assetType) {
                case "SIGNATURE" -> {
                    if ("BANK".equals(scope)) {
                        // Chữ ký ngân hàng bắt buộc phải nằm trong danh sách allowedAssetIds do admin cấp phép
                        if (!(spec.get("allowedAssetIds") instanceof Collection<?> allowed && !allowed.isEmpty())) {
                            throw new Appexception(ErrorCode.UNAUTHORIZED);
                        }
                        yield "assets/signature/bank/" + assetId + "." + ext;
                    }
                    if (!SAFE_ASSET_ID.matcher(ownerUserId).matches()) {
                        throw new Appexception(ErrorCode.UNAUTHORIZED);
                    }
                    // Luôn dùng doc.ownerUserId đã xác thực, không tin ownerUserId trong requestPayload -> chặn tuyệt đối IDOR
                    yield "assets/signature/" + ownerUserId + "/" + assetId + "." + ext;
                }
                case "LOGO" -> "assets/logo/" + assetId + "." + ext;
                case "COMPANY_SEAL" -> "assets/seal/" + assetId + "." + ext;
                case "IMAGE" -> {
                    if ("SHARED".equals(scope)) {
                        yield "assets/image/shared/" + assetId + "." + ext;
                    }
                    if (!SAFE_ASSET_ID.matcher(ownerUserId).matches()) {
                        throw new Appexception(ErrorCode.UNAUTHORIZED);
                    }
                    yield "assets/image/" + ownerUserId + "/" + assetId + "." + ext;
                }
                default -> throw new Appexception(ErrorCode.VALIDATION_ERROR);
            };

            validateObjectKeyForAssetType(resolvedKey, assetType, "OWNER".equals(scope) ? ownerUserId : null);
            return new ResolvedReference(assetId, resolvedKey);
        }
        return null;
    }

    // Kiểm tra từng segment của objectKey theo ranh giới thư mục (KHÔNG dùng startsWith đơn thuần)
    public static void validateObjectKeyForAssetType(String objectKey, String assetType, String expectedOwnerSegment) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        String trimmed = objectKey.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("://") || lower.startsWith("http:") || lower.startsWith("https:")
                || lower.startsWith("file:") || lower.startsWith("data:") || lower.startsWith("s3:")
                || trimmed.startsWith("/") || trimmed.endsWith("/") || trimmed.contains("\\")) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch <= 0x1F || ch == 0x7F) {
                throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
            }
        }

        String[] segments = trimmed.split("/", -1);
        if (segments.length < 3) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        for (String seg : segments) {
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg) || !SAFE_SEGMENT.matcher(seg).matches()) {
                throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
            }
        }

        if (!"assets".equals(segments[0])) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        String expectedCategory = switch (assetType) {
            case "LOGO" -> "logo";
            case "SIGNATURE" -> "signature";
            case "COMPANY_SEAL" -> "seal";
            case "IMAGE" -> "image";
            default -> throw new Appexception(ErrorCode.VALIDATION_ERROR);
        };
        if (!expectedCategory.equals(segments[1])) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        if (expectedOwnerSegment != null && !expectedOwnerSegment.isBlank()) {
            if (segments.length < 4 || !expectedOwnerSegment.equals(segments[2])) {
                throw new Appexception(ErrorCode.UNAUTHORIZED);
            }
        }
    }

    // Tải bytes từ S3 (ưu tiên versionId đã pin nếu có): phân biệt rõ 404 (DOC_ARTIFACT_NOT_FOUND) với lỗi S3 tạm thời (DOC_STORAGE_ERROR -> TRANSIENT retry)
    private byte[] fetchRequiredBytes(String objectKey, String versionId) {
        if (!storagePort.exists(objectKey)) {
            throw new Appexception(ErrorCode.DOC_ARTIFACT_NOT_FOUND);
        }
        byte[] bytes = (versionId != null && !versionId.isBlank())
                ? storagePort.getBytes(objectKey, versionId)
                : storagePort.getBytes(objectKey);
        if (bytes == null || bytes.length == 0) {
            throw new Appexception(ErrorCode.DOC_ARTIFACT_NOT_FOUND);
        }
        return bytes;
    }

    // Kiểm tra bảo mật & chống decompression bomb: dung lượng -> magic bytes -> MIME độc lập -> ImageReader dimensions -> decode thật
    public ValidatedImage validateAndDecodeImage(byte[] bytes, String declaredContentType) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }

        String detectedFormat = detectFormatByMagicBytes(bytes);
        if (detectedFormat == null) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        String detectedContentType = "PNG".equals(detectedFormat) ? "image/png" : "image/jpeg";

        // Nếu có khai báo contentType thì phải khớp độc lập với magic bytes (chặn giả mạo MIME / SVG)
        if (declaredContentType != null && !declaredContentType.isBlank()) {
            String normMime = declaredContentType.trim().toLowerCase(Locale.ROOT);
            if (!detectedContentType.equals(normMime)) {
                throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
            }
        }

        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (iis == null) {
                throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
            }
            ImageReader reader = readers.next();
            try {
                String readerFormat = reader.getFormatName() != null ? reader.getFormatName().trim().toUpperCase(Locale.ROOT) : "";
                boolean formatMatches = ("PNG".equals(detectedFormat) && "PNG".equals(readerFormat))
                        || ("JPEG".equals(detectedFormat) && ("JPEG".equals(readerFormat) || "JPG".equals(readerFormat)));
                if (!formatMatches) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }

                reader.setInput(iis, true, true);
                // Đọc kích thước từ header trước khi decode đầy đủ để chặn pixel-flood / OOM bomb
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                long totalPixels = (long) width * (long) height;
                if (width <= 0 || height <= 0 || width > MAX_DIMENSION_PX || height > MAX_DIMENSION_PX || totalPixels > MAX_TOTAL_PIXELS) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }

                BufferedImage decoded = reader.read(0);
                if (decoded == null || decoded.getWidth() != width || decoded.getHeight() != height) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }
                return new ValidatedImage(detectedFormat, detectedContentType, width, height);
            } finally {
                reader.dispose();
            }
        } catch (Appexception ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
    }

    // Nguồn tính toán kích thước duy nhất giữ đúng tỷ lệ khung hình: scale = min(maxWidth/width, maxHeight/height)
    public static int[] computeTargetDimensions(int width, int height, int maxWidth, int maxHeight) {
        if (width <= 0 || height <= 0) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        if (maxWidth <= 0 && maxHeight <= 0) {
            return new int[]{width, height};
        }
        double scale;
        if (maxWidth > 0 && maxHeight > 0) {
            scale = Math.min((double) maxWidth / width, (double) maxHeight / height);
        } else if (maxWidth > 0) {
            scale = (double) maxWidth / width;
        } else {
            scale = (double) maxHeight / height;
        }
        int targetW = Math.max(1, (int) Math.round(width * scale));
        int targetH = Math.max(1, (int) Math.round(height * scale));
        return new int[]{targetW, targetH};
    }

    private String detectFormatByMagicBytes(byte[] bytes) {
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47
                && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "PNG";
        }
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "JPEG";
        }
        return null;
    }

    private static String normalizeAssetType(Object raw) {
        if (raw == null || raw.toString().isBlank()) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        String type = raw.toString().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ASSET_TYPES.contains(type)) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        return type;
    }

    private static int parseInt(Object raw, int fallback) {
        if (raw instanceof Number n) return n.intValue();
        if (raw != null && !raw.toString().isBlank()) {
            try {
                return Integer.parseInt(raw.toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private record ResolvedReference(String assetId, String objectKey) {
    }

    public record ValidatedImage(String format, String contentType, int widthPx, int heightPx) {
    }

    public record ResolvedAssets(
            Map<String, DocumentModel.ImageAsset> images,
            Map<String, Map<String, Object>> snapshotMetadata) {
        public static ResolvedAssets empty() {
            return new ResolvedAssets(Map.of(), Map.of());
        }
    }
}
