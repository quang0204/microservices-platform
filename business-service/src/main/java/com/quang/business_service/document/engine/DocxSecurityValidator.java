package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

// Kiểm tra bảo mật file DOCX upload: magic bytes, cấu trúc OOXML, chặn macro VBA, chống ZIP bomb & path traversal
@Component
public class DocxSecurityValidator {

    public static final long MAX_COMPRESSED_SIZE_BYTES = 10L * 1024 * 1024;    // 10 MB
    public static final long MAX_UNCOMPRESSED_SIZE_BYTES = 50L * 1024 * 1024;  // 50 MB
    public static final int MAX_ENTRY_COUNT = 500;
    public static final double MAX_COMPRESSION_RATIO = 100.0;

    private static final byte[] ZIP_MAGIC = new byte[]{0x50, 0x4B, 0x03, 0x04};

    public void validate(byte[] content, String originalFileName) {
        if (content == null || content.length == 0) {
            throw new Appexception(ErrorCode.FILE_EMPTY);
        }
        if (content.length > MAX_COMPRESSED_SIZE_BYTES) {
            throw new Appexception(ErrorCode.FILE_TOO_LARGE);
        }
        if (originalFileName == null || !originalFileName.toLowerCase(Locale.ROOT).endsWith(".docx")) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        if (!hasZipMagicBytes(content)) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }

        boolean hasContentTypes = false;
        boolean hasDocumentXml = false;
        int entryCount = 0;
        long totalUncompressed = 0L;
        byte[] buffer = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }
                String name = entry.getName();
                if (name == null || name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("vbaproject.bin") || (lower.endsWith(".bin") && lower.contains("vba"))) {
                    throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                }
                if ("[content_types].xml".equals(lower)) {
                    hasContentTypes = true;
                } else if ("word/document.xml".equals(lower)) {
                    hasDocumentXml = true;
                }

                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalUncompressed += read;
                    if (totalUncompressed > MAX_UNCOMPRESSED_SIZE_BYTES) {
                        throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
                    }
                }
                zis.closeEntry();
            }
        } catch (Appexception ex) {
            throw ex;
        } catch (IOException ex) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }

        if (!hasContentTypes || !hasDocumentXml) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        if ((double) totalUncompressed / content.length > MAX_COMPRESSION_RATIO) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
    }

    private boolean hasZipMagicBytes(byte[] content) {
        if (content.length < ZIP_MAGIC.length) return false;
        for (int i = 0; i < ZIP_MAGIC.length; i++) {
            if (content[i] != ZIP_MAGIC[i]) return false;
        }
        return true;
    }
}
