package com.quang.business_service.document.engine;

import com.deepoove.poi.XWPFTemplate;
import com.deepoove.poi.config.Configure;
import com.deepoove.poi.config.ConfigureBuilder;
import com.deepoove.poi.data.PictureRenderData;
import com.deepoove.poi.data.PictureType;
import com.deepoove.poi.data.Pictures;
import com.deepoove.poi.plugin.table.LoopRowTableRenderPolicy;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;

// DOCX Renderer thuần trình bày dùng poi-tl 1.12.2 + Apache POI 5.2.5 — không chứa logic nghiệp vụ, không bật SpEL
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class PoiTlDocxRenderer {

    DocumentStoragePort storagePort;

    public byte[] render(DocumentModel model) {
        byte[] templateBytes = storagePort.getBytes(model.getTemplateS3Key());
        verifyChecksum(templateBytes, model.getTemplateChecksumSha256(), model.getTemplateS3Key());

        Map<String, Object> renderData = new LinkedHashMap<>();
        if (model.getVariables() != null) {
            renderData.putAll(model.getVariables());
        }

        // ClearHandler: xóa sạch placeholder null/không có dữ liệu thay vì để lọt {{...}} ra hợp đồng.
        // Không bật useSpringEL() để ngăn chặn mọi nguy cơ thực thi Java code tùy ý từ template.
        ConfigureBuilder configBuilder = Configure.builder()
                .setValidErrorHandler(new Configure.ClearHandler());

        LoopRowTableRenderPolicy tablePolicy = new LoopRowTableRenderPolicy();
        if (model.getTables() != null) {
            for (Map.Entry<String, List<Map<String, Object>>> entry : model.getTables().entrySet()) {
                List<Map<String, Object>> rows = entry.getValue() != null ? entry.getValue() : List.of();
                renderData.put(entry.getKey(), rows);
                configBuilder.bind(entry.getKey(), tablePolicy);
            }
        }

        if (model.getImages() != null) {
            for (Map.Entry<String, DocumentModel.ImageAsset> entry : model.getImages().entrySet()) {
                DocumentModel.ImageAsset asset = entry.getValue();
                if (asset != null && asset.getBytes() != null && asset.getBytes().length > 0) {
                    renderData.put(entry.getKey(), toPictureData(asset));
                }
            }
        }

        byte[] outputBytes = renderSingleDocx(templateBytes, renderData, configBuilder.build());
        validateRenderedDocx(outputBytes);
        return outputBytes;
    }

    private PictureRenderData toPictureData(DocumentModel.ImageAsset asset) {
        PictureType type = "JPEG".equalsIgnoreCase(asset.getFormat()) || "JPG".equalsIgnoreCase(asset.getFormat())
                ? PictureType.JPEG
                : PictureType.PNG;
        Pictures.PictureBuilder builder = Pictures.ofBytes(asset.getBytes(), type);
        if (asset.getWidthPx() > 0 && asset.getHeightPx() > 0) {
            builder.size(asset.getWidthPx(), asset.getHeightPx());
        }
        return builder.create();
    }

    private byte[] renderSingleDocx(byte[] templateBytes, Map<String, Object> data, Configure config) {
        try (XWPFTemplate template = XWPFTemplate.compile(new ByteArrayInputStream(templateBytes), config);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            template.render(data);
            template.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            log.error("[DocxRenderer] Lỗi render mẫu poi-tl: {}", ex.getMessage());
            throw new Appexception(ErrorCode.DOC_RENDER_FAILED);
        }
    }

    private void verifyChecksum(byte[] bytes, String expectedSha256, String s3Key) {
        if (expectedSha256 == null || expectedSha256.isBlank()) return;
        String actual = S3DocumentStorageAdapter.sha256Hex(bytes);
        if (!expectedSha256.equalsIgnoreCase(actual)) {
            log.error("[DocxRenderer] Sai lệch checksum SHA-256 cho key={}: mong đợi={}, thực tế={}", s3Key, expectedSha256, actual);
            throw new Appexception(ErrorCode.DOC_CHECKSUM_MISMATCH);
        }
    }

    private void validateRenderedDocx(byte[] docxBytes) {
        if (docxBytes == null || docxBytes.length == 0) {
            throw new Appexception(ErrorCode.DOC_RENDER_FAILED);
        }
        try (XWPFDocument check = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            if (check.getParagraphs().isEmpty() && check.getTables().isEmpty()) {
                throw new Appexception(ErrorCode.DOC_RENDER_FAILED);
            }
        } catch (Appexception ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("[DocxRenderer] File DOCX sau khi render bị lỗi cấu trúc: {}", ex.getMessage());
            throw new Appexception(ErrorCode.DOC_RENDER_FAILED);
        }
    }
}
