package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

// Dùng Apache PDFBox kiểm tra cấu trúc file PDF thật (header %PDF-, không hỏng, số trang >= 1)
@Component
@Slf4j
public class PdfValidator {

    public int validateAndCountPages(byte[] pdfBytes) {
        if (pdfBytes == null || pdfBytes.length < 5) {
            throw new Appexception(ErrorCode.DOC_PDF_VALIDATION_FAILED);
        }
        String header = new String(pdfBytes, 0, 5, StandardCharsets.US_ASCII);
        if (!"%PDF-".equals(header)) {
            throw new Appexception(ErrorCode.DOC_PDF_VALIDATION_FAILED);
        }
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            int pages = doc.getNumberOfPages();
            if (pages < 1) {
                throw new Appexception(ErrorCode.DOC_PDF_VALIDATION_FAILED);
            }
            return pages;
        } catch (Appexception ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("[PdfValidator] Kiểm tra cấu trúc PDF thất bại: {}", ex.getMessage());
            throw new Appexception(ErrorCode.DOC_PDF_VALIDATION_FAILED);
        }
    }
}
