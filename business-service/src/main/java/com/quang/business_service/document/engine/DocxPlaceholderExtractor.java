package com.quang.business_service.document.engine;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.apache.poi.xwpf.usermodel.*;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Trích xuất tất cả placeholder {{...}} từ DOCX để lưu metadata kiểm tra mẫu
@Component
public class DocxPlaceholderExtractor {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{([^{}]+)}}");

    public List<String> extract(byte[] docxBytes) {
        Set<String> found = new LinkedHashSet<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            collectParagraphs(doc.getParagraphs(), found);
            collectTables(doc.getTables(), found);
            for (XWPFHeader header : doc.getHeaderList()) {
                collectParagraphs(header.getParagraphs(), found);
                collectTables(header.getTables(), found);
            }
            for (XWPFFooter footer : doc.getFooterList()) {
                collectParagraphs(footer.getParagraphs(), found);
                collectTables(footer.getTables(), found);
            }
        } catch (IOException ex) {
            throw new Appexception(ErrorCode.DOC_SECURITY_VIOLATION);
        }
        return new ArrayList<>(found);
    }

    private void collectTables(List<XWPFTable> tables, Set<String> found) {
        for (XWPFTable table : tables) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    collectParagraphs(cell.getParagraphs(), found);
                    collectTables(cell.getTables(), found);
                }
            }
        }
    }

    private void collectParagraphs(List<XWPFParagraph> paragraphs, Set<String> found) {
        for (XWPFParagraph p : paragraphs) {
            String text = p.getText();
            if (text == null || !text.contains("{{")) continue;
            Matcher matcher = PLACEHOLDER_PATTERN.matcher(text);
            while (matcher.find()) {
                String token = matcher.group(1).trim();
                if (!token.isEmpty()) found.add(token);
            }
        }
    }
}
