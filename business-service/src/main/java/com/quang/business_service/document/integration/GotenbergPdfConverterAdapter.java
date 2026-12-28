package com.quang.business_service.document.integration;

import com.quang.business_service.config.GotenbergConverter;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class GotenbergPdfConverterAdapter implements PdfConverterPort {

    GotenbergConverter gotenbergConverter;

    @Override
    public byte[] convertDocxToPdf(byte[] docxBytes, String fileName) {
        try {
            String safeName = (fileName != null && fileName.endsWith(".docx")) ? fileName : "document.docx";
            return gotenbergConverter.convertToPdfBytes(docxBytes, safeName);
        } catch (Exception ex) {
            log.error("[PdfConverter] Chuyển đổi Gotenberg thất bại cho file={}: {}", fileName, ex.getMessage());
            throw new Appexception(ErrorCode.DOC_PDF_CONVERSION_FAILED);
        }
    }

    @Override
    public String engineVersion() {
        return "gotenberg-libreoffice:8";
    }
}
