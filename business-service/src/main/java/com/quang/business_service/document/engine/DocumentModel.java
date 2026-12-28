package com.quang.business_service.document.engine;

import lombok.*;
import lombok.experimental.FieldDefaults;

import java.util.List;
import java.util.Map;

// Mô hình tài liệu trung gian sau khi xử lý DataResolver -> RuleEngine (đầu vào duy nhất của DOCX Renderer)
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class DocumentModel {
    public static final String RENDERER_ENGINE_VERSION = "poi-tl:1.12.2";

    String documentId;
    String documentNo;
    String docTypeCode;
    Long templateId;
    String templateS3Key;
    String templateChecksumSha256;
    Map<String, Object> variables;
    Map<String, List<Map<String, Object>>> tables;
    Map<String, ImageAsset> images;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @FieldDefaults(level = AccessLevel.PRIVATE)
    public static class ImageAsset {
        byte[] bytes;
        String format; // PNG, JPEG
        int widthPx;
        int heightPx;
    }
}
