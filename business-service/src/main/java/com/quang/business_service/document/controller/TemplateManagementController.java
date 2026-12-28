package com.quang.business_service.document.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.service.TemplateManagementService;
import com.quang.common.dto.ApiResponse;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/documents/templates")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@PreAuthorize("hasRole('ADMIN')")
public class TemplateManagementController {

    static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    TemplateManagementService templateManagementService;

    // Upload phiên bản mẫu DOCX mới (DRAFT, tự tăng version), hỗ trợ truyền cấu hình ruleConfigJson
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TemplateArtifactSummaryResponse> uploadTemplate(
            @RequestParam("docTypeCode") String docTypeCode,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "requiresApproval", defaultValue = "true") boolean requiresApproval,
            @RequestParam(value = "ruleKey", required = false) String ruleKey,
            @RequestParam(value = "ruleConfigJson", required = false) String ruleConfigJson,
            @RequestParam("file") MultipartFile file) throws IOException {
        Map<String, Object> ruleConfig = parseRuleConfig(ruleConfigJson);
        return ApiResponse.<TemplateArtifactSummaryResponse>builder()
                .code(201)
                .result(templateManagementService.uploadTemplate(
                        docTypeCode, name, description, requiresApproval, ruleKey, ruleConfig,
                        file.getBytes(), file.getOriginalFilename()))
                .build();
    }

    // Phát hành phiên bản mẫu DOCX (bất biến, kiểm tra hợp lệ ruleKey & ruleConfig trước khi publish)
    @PostMapping("/{id}/publish")
    public ApiResponse<TemplateArtifactSummaryResponse> publishTemplate(@PathVariable("id") Long id) {
        return ApiResponse.<TemplateArtifactSummaryResponse>builder()
                .code(200)
                .result(templateManagementService.publishTemplate(id))
                .build();
    }

    private Map<String, Object> parseRuleConfig(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return null;
        try {
            return MAPPER.readValue(rawJson, new TypeReference<>() {});
        } catch (Exception ex) {
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
    }
}
