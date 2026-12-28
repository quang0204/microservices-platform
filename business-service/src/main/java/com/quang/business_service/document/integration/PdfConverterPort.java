package com.quang.business_service.document.integration;

// Abstraction chuyển đổi DOCX -> PDF (dễ cắm thêm AsposePdfConverter sau này nếu cần)
public interface PdfConverterPort {
    byte[] convertDocxToPdf(byte[] docxBytes, String fileName);

    String engineVersion();
}
