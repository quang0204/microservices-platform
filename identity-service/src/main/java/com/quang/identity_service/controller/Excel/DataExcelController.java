package com.quang.identity_service.controller.Excel;

import com.quang.identity_service.dto.ExportFilter;
import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.response.ExportResponse;
import com.quang.identity_service.entity.Excel.ExcelCheckPoint;
import com.quang.identity_service.service.Excel.ExcelExportService;
import com.quang.identity_service.service.Excel.ExcelImportService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

@RestController
@RequiredArgsConstructor
@RequestMapping("/excel")
public class DataExcelController {
    private final ExcelImportService  excelImportService;
    private final ExcelExportService excelExportService;
    @PostMapping("/import")
    public ApiResponse<Void> importExcel(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            return ApiResponse.<Void>
            builder()
                    .code(200)
                    .message("File Rỗng")

                    .build();
        }
        File tempFile = File.createTempFile("upload_", "_" + file.getOriginalFilename());
        file.transferTo(tempFile);

    try {
        ExcelCheckPoint excelCheckPoint = excelImportService.processExcel(tempFile);
        return ApiResponse.<Void>builder()
                .code(200).message("Đọc thành công").build();
    } finally {
        if (tempFile.exists()) {
            tempFile.delete();
        }
    }

}
    @GetMapping("/export")
    public ApiResponse<ExportResponse> download(@ModelAttribute ExportFilter filter, HttpServletResponse response) throws IOException {
       String id= excelExportService.exportExcel(filter);
        return ApiResponse.<ExportResponse>builder()
                .result(ExportResponse.builder()
                        .Id(id)
                        .expiresInSeconds(15 * 60)
                        .build())
                .build();
    }
    @GetMapping("/export/{id}/url")
    public ApiResponse<String> getUrl(@PathVariable String id) {
        return ApiResponse.<String>builder()
                .code(200)
                .result(excelExportService.getDownloadUrl(id))
                .build();
}}
