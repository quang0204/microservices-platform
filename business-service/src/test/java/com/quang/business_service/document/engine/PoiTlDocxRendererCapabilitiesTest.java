package com.quang.business_service.document.engine;

import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

// Kiểm thử năng lực thực tế của PoiTlDocxRenderer (poi-tl 1.12.2 + Apache POI 5.2.5) trên file DOCX thật
@ExtendWith(MockitoExtension.class)
class PoiTlDocxRendererCapabilitiesTest {

    // 1x1 PNG hợp lệ (dùng để test chèn ảnh thật vào DOCX)
    private static final byte[] SAMPLE_PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");

    @Mock DocumentStoragePort storagePort;
    private PoiTlDocxRenderer renderer;

    @BeforeEach
    void setUp() {
        renderer = new PoiTlDocxRenderer(storagePort);
    }

    @Test
    void rendersNestedObjectsNullHandlingSplitRunsHeaderFooterAndVietnameseUnicode() throws Exception {
        byte[] templateBytes = buildHeaderFooterAndSplitRunTemplate();
        when(storagePort.getBytes("tpl/nested.docx")).thenReturn(templateBytes);

        DocumentModel model = DocumentModel.builder()
                .documentId("doc-1")
                .documentNo("HD-2026-001")
                .templateS3Key("tpl/nested.docx")
                .templateChecksumSha256(S3DocumentStorageAdapter.sha256Hex(templateBytes))
                .variables(Map.of(
                        "document_no", "HD-2026-001",
                        "signed_date", DocumentFormatter.formatDate(LocalDate.of(2026, 12, 21)),
                        "customer", Map.of(
                                "full_name", "Nguyễn Thị Ánh Tuyết",
                                "address", Map.of("city", "Thành phố Hồ Chí Minh"))))
                .tables(Map.of())
                .build();

        byte[] rendered = renderer.render(model);
        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(rendered))) {
            String body = allParagraphText(out);
            assertTrue(body.contains("Nguyễn Thị Ánh Tuyết"), "Phải giữ đúng tiếng Việt Unicode và ghép split-run");
            assertTrue(body.contains("Thành phố Hồ Chí Minh"), "Phải hỗ trợ nested object 2 cấp");
            assertFalse(body.contains("{{missing_optional}}"), "Null/missing placeholder phải được ClearHandler xóa sạch");

            String header = out.getHeaderList().stream()
                    .flatMap(h -> h.getParagraphs().stream()).map(XWPFParagraph::getText).collect(Collectors.joining("\n"));
            assertTrue(header.contains("HD-2026-001"), "Phải render placeholder trong Header");

            String footer = out.getFooterList().stream()
                    .flatMap(f -> f.getParagraphs().stream()).map(XWPFParagraph::getText).collect(Collectors.joining("\n"));
            assertTrue(footer.contains("21/12/2026"), "Phải render placeholder trong Footer");
        }
    }

    @Test
    void rendersConditionalSectionsRepeatingParagraphsRepeatingTableAndImages() throws Exception {
        byte[] templateBytes = buildRichCapabilitiesTemplate();
        when(storagePort.getBytes("tpl/rich.docx")).thenReturn(templateBytes);

        DocumentModel model = DocumentModel.builder()
                .documentId("doc-2")
                .documentNo("BH-2026-002")
                .templateS3Key("tpl/rich.docx")
                .templateChecksumSha256(S3DocumentStorageAdapter.sha256Hex(templateBytes))
                .variables(Map.of(
                        "has_beneficiary", true,
                        "no_beneficiary", false,
                        "appendices", List.of(
                                Map.of("code", "PL-01", "title", "Điều khoản Bảo hiểm Tai nạn"),
                                Map.of("code", "PL-02", "title", "Điều khoản Hỗ trợ Viện phí"))))
                .tables(Map.of(
                        "benefits", List.of(
                                Map.of("stt", "1", "name", "Tử vong do tai nạn", "limit", "1.000.000.000 VNĐ"),
                                Map.of("stt", "2", "name", "Nằm viện nội trú", "limit", "2.000.000 VNĐ/ngày"))))
                .images(Map.of(
                        "logo", DocumentModel.ImageAsset.builder()
                                .bytes(SAMPLE_PNG).format("PNG").widthPx(80).heightPx(40).build()))
                .build();

        byte[] rendered = renderer.render(model);
        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(rendered))) {
            String body = allParagraphText(out);
            assertTrue(body.contains("MỤC NGƯỜI THỤ HƯỞNG ĐƯỢC BẬT"));
            assertFalse(body.contains("KHÔNG CÓ NGƯỜI THỤ HƯỞNG"));
            assertTrue(body.contains("PL-01: Điều khoản Bảo hiểm Tai nạn"));
            assertTrue(body.contains("PL-02: Điều khoản Hỗ trợ Viện phí"));

            assertEquals(1, out.getTables().size());
            XWPFTable table = out.getTables().get(0);
            // 1 dòng header + 2 dòng dữ liệu
            assertEquals(3, table.getRows().size());
            assertTrue(table.getRow(1).getCell(1).getText().contains("Tử vong do tai nạn"));
            assertTrue(table.getRow(2).getCell(2).getText().contains("2.000.000 VNĐ/ngày"));

            assertFalse(out.getAllPictures().isEmpty(), "Ảnh logo phải được nhúng vào DOCX");
        }
    }

    @Test
    void emptyCollectionAndFalseConditionHideSectionsAndLeaveNoGarbageTokens() throws Exception {
        byte[] templateBytes = buildRichCapabilitiesTemplate();
        when(storagePort.getBytes("tpl/empty.docx")).thenReturn(templateBytes);

        DocumentModel model = DocumentModel.builder()
                .documentId("doc-3")
                .documentNo("BH-2026-003")
                .templateS3Key("tpl/empty.docx")
                .templateChecksumSha256(S3DocumentStorageAdapter.sha256Hex(templateBytes))
                .variables(Map.of(
                        "has_beneficiary", false,
                        "no_beneficiary", true,
                        "appendices", List.of()))
                .tables(Map.of("benefits", List.of()))
                .build();

        byte[] rendered = renderer.render(model);
        try (XWPFDocument out = new XWPFDocument(new ByteArrayInputStream(rendered))) {
            String body = allParagraphText(out);
            assertFalse(body.contains("MỤC NGƯỜI THỤ HƯỞNG ĐƯỢC BẬT"));
            assertTrue(body.contains("KHÔNG CÓ NGƯỜI THỤ HƯỞNG"));
            assertFalse(body.contains("{{"));
            // Chỉ còn dòng header khi danh sách bảng rỗng
            assertEquals(1, out.getTables().get(0).getRows().size());
        }
    }

    @Test
    void documentFormatterFormatsCurrencyWordsDatesAndPercentAccurately() {
        assertEquals("21/12/2026", DocumentFormatter.formatDate(LocalDate.of(2026, 12, 21)));
        assertEquals("1.500.000.000 VNĐ", DocumentFormatter.formatVnd(new BigDecimal("1500000000")));
        assertEquals("Một tỷ năm trăm triệu đồng", DocumentFormatter.amountToVietnameseWords(new BigDecimal("1500000000")));
        assertEquals("Hai mươi lăm triệu không trăm lẻ năm nghìn đồng", DocumentFormatter.amountToVietnameseWords(new BigDecimal("25005000")));
        assertEquals("8.5%", DocumentFormatter.formatPercent(new BigDecimal("8.50")));
        assertEquals("", DocumentFormatter.formatVnd(null));
    }

    private byte[] buildHeaderFooterAndSplitRunTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
            header.createParagraph().createRun().setText("Số hợp đồng: {{document_no}}");

            XWPFFooter footer = doc.createFooter(HeaderFooterType.DEFAULT);
            footer.createParagraph().createRun().setText("Ngày ký: {{signed_date}}");

            // Cố tình chia 1 placeholder thành 3 text runs khác nhau như Microsoft Word thường làm
            XWPFParagraph splitP = doc.createParagraph();
            splitP.createRun().setText("Khách hàng: {{customer");
            splitP.createRun().setText(".full_");
            splitP.createRun().setText("name}}");

            doc.createParagraph().createRun().setText("Địa chỉ: {{customer.address.city}}");
            doc.createParagraph().createRun().setText("Ghi chú: {{missing_optional}}");

            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private byte[] buildRichCapabilitiesTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText("Logo: {{@logo}}");
            doc.createParagraph().createRun().setText("{{?has_beneficiary}}MỤC NGƯỜI THỤ HƯỞNG ĐƯỢC BẬT{{/has_beneficiary}}");
            doc.createParagraph().createRun().setText("{{?no_beneficiary}}KHÔNG CÓ NGƯỜI THỤ HƯỞNG{{/no_beneficiary}}");
            doc.createParagraph().createRun().setText("{{?appendices}}Phụ lục {{code}}: {{title}}{{/appendices}}");

            // Bảng lặp dòng 2 dòng chuẩn LoopRowTableRenderPolicy của poi-tl 1.12.2:
            // Dòng 0: Header chứa anchor {{benefits}} (tự xóa sau render); Dòng 1: template row [col]
            XWPFTable table = doc.createTable(2, 3);
            table.getRow(0).getCell(0).setText("STT");
            table.getRow(0).getCell(1).setText("Quyền lợi");
            table.getRow(0).getCell(2).setText("Hạn mức{{benefits}}");

            table.getRow(1).getCell(0).setText("[stt]");
            table.getRow(1).getCell(1).setText("[name]");
            table.getRow(1).getCell(2).setText("[limit]");

            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private String allParagraphText(XWPFDocument doc) {
        return doc.getParagraphs().stream().map(XWPFParagraph::getText).collect(Collectors.joining("\n"));
    }
}
