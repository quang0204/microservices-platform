package com.quang.business_service.document.controller;

import com.quang.business_service.document.dto.request.ApprovalDecisionRequest;
import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.DocumentDownloadResponse;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.enums.ArtifactType;
import com.quang.business_service.document.service.DocumentApprovalService;
import com.quang.business_service.document.service.DocumentDownloadService;
import com.quang.business_service.document.service.DocumentGenerationService;
import com.quang.business_service.document.worker.PdfConversionWorker;
import com.quang.common.dto.ApiResponse;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/documents")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class DocumentController {

    DocumentGenerationService generationService;
    DocumentApprovalService approvalService;
    DocumentDownloadService downloadService;
    PdfConversionWorker pdfConversionWorker;

    // Maker/Admin gửi yêu cầu sinh tài liệu bất đồng bộ (202 Accepted) — bắt buộc Idempotency-Key
    @PostMapping("/generate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAnyRole('ADMIN', 'MAKER')")
    public ApiResponse<GenerateDocumentResponse> generate(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody GenerateDocumentRequest request) {
        return ApiResponse.<GenerateDocumentResponse>builder()
                .code(202)
                .message("Đã tiếp nhận yêu cầu sinh tài liệu")
                .result(generationService.submitGenerationRequest(request, idempotencyKey))
                .build();
    }

    // Xem trạng thái xử lý tài liệu
    @GetMapping("/{documentId}")
    public ApiResponse<GenerateDocumentResponse> getStatus(@PathVariable("documentId") String documentId) {
        return ApiResponse.<GenerateDocumentResponse>builder()
                .code(200)
                .result(generationService.getStatus(documentId))
                .build();
    }

    // Admin thử lại bước convert PDF (giữ nguyên file DOCX đã sinh)
    @PostMapping("/{documentId}/retry-pdf")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<Void> retryPdf(@PathVariable("documentId") String documentId) {
        pdfConversionWorker.triggerManualPdfRetry(documentId);
        return ApiResponse.<Void>builder()
                .code(202)
                .message("Đã đưa yêu cầu thử lại chuyển đổi PDF vào hàng đợi")
                .build();
    }

    // Checker phê duyệt tài liệu (Maker != Checker)
    @PostMapping("/{documentId}/approve")
    @PreAuthorize("hasRole('CHECKER')")
    public ApiResponse<GenerateDocumentResponse> approve(
            @PathVariable("documentId") String documentId,
            @Valid @RequestBody(required = false) ApprovalDecisionRequest request) {
        String comment = request != null ? request.getComment() : null;
        return ApiResponse.<GenerateDocumentResponse>builder()
                .code(200)
                .message("Đã phê duyệt tài liệu")
                .result(approvalService.approve(documentId, comment))
                .build();
    }

    // Checker từ chối tài liệu
    @PostMapping("/{documentId}/reject")
    @PreAuthorize("hasRole('CHECKER')")
    public ApiResponse<GenerateDocumentResponse> reject(
            @PathVariable("documentId") String documentId,
            @Valid @RequestBody ApprovalDecisionRequest request) {
        return ApiResponse.<GenerateDocumentResponse>builder()
                .code(200)
                .message("Đã từ chối tài liệu")
                .result(approvalService.reject(documentId, request != null ? request.getComment() : null))
                .build();
    }

    // Phát hành tài liệu đã duyệt (APPROVED -> RELEASED)
    @PostMapping("/{documentId}/release")
    @PreAuthorize("hasAnyRole('CHECKER', 'ADMIN')")
    public ApiResponse<GenerateDocumentResponse> release(@PathVariable("documentId") String documentId) {
        return ApiResponse.<GenerateDocumentResponse>builder()
                .code(200)
                .message("Đã phát hành tài liệu")
                .result(approvalService.release(documentId))
                .build();
    }

    // Lấy Presigned URL ngắn hạn tải tài liệu
    @GetMapping("/{documentId}/download")
    public ApiResponse<DocumentDownloadResponse> download(
            @PathVariable("documentId") String documentId,
            @RequestParam(value = "format", defaultValue = "PDF") ArtifactType format) {
        return ApiResponse.<DocumentDownloadResponse>builder()
                .code(200)
                .result(downloadService.getDownloadUrl(documentId, format))
                .build();
    }
}
