package com.quang.business_service.document.engine;

import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

// Phase 5 Unit Tests: ImageAssetResolver (happy path, not found, MIME, magic bytes, oversize, corrupt, IDOR, SSRF/traversal, aspect ratio, snapshot checksum)
@ExtendWith(MockitoExtension.class)
class ImageAssetResolverTest {

    @Mock DocumentStoragePort storagePort;

    private ImageAssetResolver resolver;
    private byte[] validPng400x200;
    private byte[] validJpeg200x200;

    @BeforeEach
    void setUp() throws Exception {
        resolver = new ImageAssetResolver(storagePort);
        validPng400x200 = createImageBytes(400, 200, "png", Color.BLUE);
        validJpeg200x200 = createImageBytes(200, 200, "jpg", Color.RED);
    }

    @Test
    void resolvesTemplateLogoAndOwnerSignatureWithAspectRatioAndSnapshotMetadata() {
        String logoKey = "assets/logo/lps-bank-v1.png";
        String sigKey = "assets/signature/user_01/sig-2026-v1.png";
        when(storagePort.exists(logoKey)).thenReturn(true);
        when(storagePort.getBytes(logoKey)).thenReturn(validPng400x200);
        when(storagePort.exists(sigKey)).thenReturn(true);
        when(storagePort.getBytes(sigKey)).thenReturn(validJpeg200x200);

        DocumentTemplate tpl = DocumentTemplate.builder()
                .ruleConfig(Map.of("imageAssets", Map.of(
                        "logo", Map.of("assetType", "LOGO", "s3Key", logoKey, "required", true, "maxWidthPx", 120, "maxHeightPx", 120),
                        "signature", Map.of("assetType", "SIGNATURE", "sourceField", "signatureAssetId", "required", true, "maxWidthPx", 100, "maxHeightPx", 80))))
                .build();
        GeneratedDocument doc = GeneratedDocument.builder().id("doc-1").ownerUserId("user_01").build();

        ImageAssetResolver.ResolvedAssets res = resolver.resolveForFirstAttempt(
                doc, tpl, Map.of("signatureAssetId", "sig-2026-v1"));

        // Logo 400x200 fit vào 120x120 -> giữ tỷ lệ 2:1 thành 120x60
        DocumentModel.ImageAsset logo = res.images().get("logo");
        assertNotNull(logo);
        assertEquals("PNG", logo.getFormat());
        assertEquals(120, logo.getWidthPx());
        assertEquals(60, logo.getHeightPx());

        // Signature 200x200 fit vào 100x80 -> giữ tỷ lệ 1:1 thành 80x80
        DocumentModel.ImageAsset sig = res.images().get("signature");
        assertNotNull(sig);
        assertEquals("JPEG", sig.getFormat());
        assertEquals(80, sig.getWidthPx());
        assertEquals(80, sig.getHeightPx());

        // Snapshot chỉ chứa metadata + SHA-256, không chứa binary
        Map<String, Object> logoMeta = res.snapshotMetadata().get("logo");
        assertEquals(logoKey, logoMeta.get("objectKey"));
        assertEquals(S3DocumentStorageAdapter.sha256Hex(validPng400x200), logoMeta.get("checksumSha256"));
        assertFalse(logoMeta.containsKey("bytes"));
    }

    @Test
    void rejectsMissingAssetOnS3AndMissingRequiredReference() {
        String missingKey = "assets/logo/missing.png";
        when(storagePort.exists(missingKey)).thenReturn(false);

        DocumentTemplate tplMissingObj = DocumentTemplate.builder()
                .ruleConfig(Map.of("imageAssets", Map.of(
                        "logo", Map.of("assetType", "LOGO", "s3Key", missingKey, "required", true))))
                .build();
        GeneratedDocument doc = GeneratedDocument.builder().id("doc-2").ownerUserId("user_01").build();

        assertEquals(ErrorCode.DOC_ARTIFACT_NOT_FOUND,
                assertThrows(Appexception.class, () -> resolver.resolveForFirstAttempt(doc, tplMissingObj, Map.of())).getErrorCode());

        // Placeholder required=true nhưng request không truyền reference -> từ chối rõ ràng
        DocumentTemplate tplMissingRef = DocumentTemplate.builder()
                .ruleConfig(Map.of("imageAssets", Map.of(
                        "signature", Map.of("assetType", "SIGNATURE", "sourceField", "signatureAssetId", "required", true))))
                .build();
        assertEquals(ErrorCode.DOC_ARTIFACT_NOT_FOUND,
                assertThrows(Appexception.class, () -> resolver.resolveForFirstAttempt(doc, tplMissingRef, Map.of())).getErrorCode());

        // Placeholder required=false và không truyền reference -> bỏ qua an toàn
        DocumentTemplate tplOptional = DocumentTemplate.builder()
                .ruleConfig(Map.of("imageAssets", Map.of(
                        "signature", Map.of("assetType", "SIGNATURE", "sourceField", "signatureAssetId", "required", false))))
                .build();
        assertTrue(resolver.resolveForFirstAttempt(doc, tplOptional, Map.of()).images().isEmpty());
    }

    @Test
    void rejectsInvalidMimeSignatureSvgOversizeAndCorruptImage() {
        // 1. MIME không khớp với magic bytes (PNG nhưng khai báo image/jpeg)
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> resolver.validateAndDecodeImage(validPng400x200, "image/jpeg")).getErrorCode());

        // 2. SVG bị từ chối (magic bytes không phải PNG/JPEG)
        byte[] svgBytes = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> resolver.validateAndDecodeImage(svgBytes, "image/svg+xml")).getErrorCode());

        // 3. File quá lớn (> 2MB)
        byte[] oversize = new byte[ImageAssetResolver.MAX_IMAGE_BYTES + 1];
        System.arraycopy(validPng400x200, 0, oversize, 0, Math.min(validPng400x200.length, 64));
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> resolver.validateAndDecodeImage(oversize, "image/png")).getErrorCode());

        // 4. Ảnh corrupt (có header PNG nhưng dữ liệu bị cắt hỏng)
        byte[] corruptPng = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x01};
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> resolver.validateAndDecodeImage(corruptPng, "image/png")).getErrorCode());
    }

    @Test
    void rejectsIdorUnauthorizedBankSignatureAndUnsafeReferences() {
        GeneratedDocument doc = GeneratedDocument.builder().id("doc-sec").ownerUserId("user_01").build();

        // 1. Client cố truyền path traversal / user khác vào sourceField -> DOC_SECURITY_VIOLATION
        DocumentTemplate tplSig = DocumentTemplate.builder()
                .ruleConfig(Map.of("imageAssets", Map.of(
                        "signature", Map.of("assetType", "SIGNATURE", "sourceField", "signatureAssetId", "required", true))))
                .build();
        for (String malicious : List.of(
                "../user_02/sig",
                "assets/signature/user_02/sig.png",
                "https://evil.com/sig.png",
                "file:///etc/passwd",
                "s3://other-bucket/sig.png")) {
            assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                    assertThrows(Appexception.class, () -> resolver.resolveForFirstAttempt(
                            doc, tplSig, Map.of("signatureAssetId", malicious))).getErrorCode(),
                    "Phải chặn reference độc hại: " + malicious);
        }

        // 2. Bank signature không nằm trong whitelist allowedAssetIds -> UNAUTHORIZED
        DocumentTemplate tplBankSig = DocumentTemplate.builder()
                .ruleConfig(Map.of("imageAssets", Map.of(
                        "signature", Map.of(
                                "assetType", "SIGNATURE",
                                "sourceField", "bankSigId",
                                "scope", "BANK",
                                "allowedAssetIds", List.of("director-a-v1"),
                                "required", true))))
                .build();
        assertEquals(ErrorCode.UNAUTHORIZED,
                assertThrows(Appexception.class, () -> resolver.resolveForFirstAttempt(
                        doc, tplBankSig, Map.of("bankSigId", "director-b-unauthorized"))).getErrorCode());

        // 3. Validate config pre-publish: cấm đường dẫn traversal, URL, prefix sai ranh giới segment, và LOGO từ sourceField không có whitelist
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> ImageAssetResolver.validateObjectKeyForAssetType("assets/logo/../seal/a.png", "LOGO", null)).getErrorCode());
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> ImageAssetResolver.validateObjectKeyForAssetType("assets/logo_evil/a.png", "LOGO", null)).getErrorCode());
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> ImageAssetResolver.validateImageAssetsConfig(Map.of(
                        "logo", Map.of("assetType", "LOGO", "sourceField", "clientLogoId")))).getErrorCode());
    }

    @Test
    void retryFromFrozenSnapshotRejectsChecksumMismatchWhenS3ObjectMutated() {
        String logoKey = "assets/logo/lps-bank-v1.png";
        String originalSha = S3DocumentStorageAdapter.sha256Hex(validPng400x200);
        Map<String, Object> frozenSnapshot = Map.of("assets", Map.of(
                "logo", Map.of(
                        "assetType", "LOGO",
                        "objectKey", logoKey,
                        "checksumSha256", originalSha,
                        "contentType", "image/png",
                        "targetWidthPx", 120,
                        "targetHeightPx", 60)));

        // Giả lập file trên S3 bị ghi đè thành ảnh khác (validJpeg200x200)
        when(storagePort.exists(logoKey)).thenReturn(true);
        when(storagePort.getBytes(logoKey)).thenReturn(validJpeg200x200);

        assertEquals(ErrorCode.DOC_CHECKSUM_MISMATCH,
                assertThrows(Appexception.class, () -> resolver.loadFromFrozenSnapshot(frozenSnapshot)).getErrorCode());
    }

    private byte[] createImageBytes(int w, int h, String fmt, Color color) throws Exception {
        BufferedImage img = new BufferedImage(w, h, "jpg".equals(fmt) ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            ImageIO.write(img, fmt, bos);
            return bos.toByteArray();
        }
    }
}
