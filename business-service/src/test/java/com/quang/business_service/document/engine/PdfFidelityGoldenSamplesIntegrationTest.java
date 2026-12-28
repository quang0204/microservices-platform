package com.quang.business_service.document.engine;

import com.quang.business_service.config.GotenbergConverter;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.GotenbergPdfConverterAdapter;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.lenient;

// Phase 7 — PDF Fidelity & Golden Samples Integration Test trên Gotenberg 8 thật có mount font Times New Roman chuẩn tiếng Việt:
// - Kiểm tra nhiều khổ trang: A4 Portrait, A4 Landscape, Letter Portrait
// - Kiểm tra font tiếng Việt nhúng thật (Times New Roman), đủ dấu tiếng Việt
// - Kiểm tra bảng dài đa trang (lặp header bảng), ngắt trang chủ động sang Phụ lục, số trang Footer (PAGE/NUMPAGES)
// - Kiểm tra Logo (Header), Chữ ký & Con dấu (Body) giữ tỷ lệ gốc, xuất Golden PDF + PNG 150 DPI cho visual sign-off
@Testcontainers
@ExtendWith(MockitoExtension.class)
class PdfFidelityGoldenSamplesIntegrationTest {

    private static final Path GOLDEN_DIR = Path.of("target", "golden-pdf-samples");
    private static final String VN_FONT = "Times New Roman";
    private static final String VN_DIACRITIC_PANGRAM =
            "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM — Độc lập - Tự do - Hạnh phúc — ĂÂĐÊÔƠƯ ăâđêôơư ẠẢẤẦẨẪẬẮẰẲẴẶẸẺẼẾỀỂỄỆỈỊỌỎỐỒỔỖỘỚỜỞỠỢỤỦỨỪỬỮỰỲỴỶỸ";

    @Container
    static final GenericContainer<?> GOTENBERG = createGotenbergWithVietnameseFonts();

    @Mock DocumentStoragePort storagePort;

    private static GotenbergPdfConverterAdapter pdfConverter;
    private static final PdfValidator pdfValidator = new PdfValidator();
    private static boolean windowsTimesFontMounted;

    private PoiTlDocxRenderer renderer;
    private byte[] logoPng;
    private byte[] signaturePng;
    private byte[] sealJpg;

    private static GenericContainer<?> createGotenbergWithVietnameseFonts() {
        GenericContainer<?> container = new GenericContainer<>("gotenberg/gotenberg:8")
                .withExposedPorts(3000)
                .waitingFor(Wait.forHttp("/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(60)));

        // Mount bộ font Times New Roman từ Windows host vào Gotenberg nếu tồn tại để kiểm chứng font ngân hàng chuẩn
        Path winFonts = Path.of("C:\\Windows\\Fonts");
        for (String fontFile : List.of("times.ttf", "timesbd.ttf", "timesi.ttf", "timesbi.ttf")) {
            Path src = winFonts.resolve(fontFile);
            if (Files.exists(src)) {
                container.withFileSystemBind(src.toString(), "/usr/local/share/fonts/bank-vn/" + fontFile, BindMode.READ_ONLY);
                windowsTimesFontMounted = true;
            }
        }
        return container;
    }

    @BeforeAll
    static void initGotenberg() throws Exception {
        Files.createDirectories(GOLDEN_DIR);
        GotenbergConverter converter = new GotenbergConverter();
        String url = "http://" + GOTENBERG.getHost() + ":" + GOTENBERG.getMappedPort(3000);
        ReflectionTestUtils.setField(converter, "baseUrl", url);
        pdfConverter = new GotenbergPdfConverterAdapter(converter);
    }

    @BeforeEach
    void setUp() throws Exception {
        renderer = new PoiTlDocxRenderer(storagePort);
        logoPng = createSampleImage(240, 80, "png", new Color(15, 76, 129), "LPS BANK");
        signaturePng = createSampleImage(300, 100, "png", new Color(25, 25, 112), "Chu ky KH");
        sealJpg = createSampleImage(180, 180, "jpg", new Color(180, 20, 20), "DAU DO");
    }

    @Test
    void golden01_a4PortraitMultiPageLongTableAppendicesPageNumbersLogoSignatureAndSeal() throws Exception {
        byte[] tplBytes = createA4PortraitLongContractTemplate();
        String sha = S3DocumentStorageAdapter.sha256Hex(tplBytes);
        lenient().when(storagePort.getBytes("templates/golden/a4_portrait.docx")).thenReturn(tplBytes);

        // Tạo bảng dài 15 quyền lợi để chắc chắn tràn sang trang 2 và kiểm tra lặp tiêu đề bảng + ngắt trang sang Phụ lục
        List<Map<String, Object>> longBenefits = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            longBenefits.add(Map.of(
                    "stt", String.valueOf(i),
                    "name", "Quyền lợi bảo hiểm mở rộng số " + i + " — Điều trị & chăm sóc toàn diện tiếng Việt có dấu",
                    "limit", (i * 100) + ".000.000 VNĐ",
                    "waiting_period", (i % 2 == 0 ? "30 ngày" : "0 ngày")));
        }
        List<Map<String, Object>> appendices = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            appendices.add(Map.of(
                    "code", "PL-0" + i,
                    "title", "Điều khoản phụ lục nghiệp vụ số " + i,
                    "summary", "Quy định chi tiết về phạm vi bảo hiểm, hồ sơ yêu cầu bồi thường và thời hạn giải quyết theo chuẩn ngân hàng."));
        }

        int[] logoDim = ImageAssetResolver.computeTargetDimensions(240, 80, 120, 40);
        int[] sigDim = ImageAssetResolver.computeTargetDimensions(300, 100, 150, 60);
        int[] sealDim = ImageAssetResolver.computeTargetDimensions(180, 180, 85, 85);

        DocumentModel model = DocumentModel.builder()
                .documentId("GOLDEN-01").documentNo("HD-BH-2026-G01").docTypeCode("INSURANCE_CONTRACT")
                .templateS3Key("templates/golden/a4_portrait.docx").templateChecksumSha256(sha)
                .variables(Map.of(
                        "document_no", "HD-BH-2026-G01",
                        "customer_name", "Công ty Cổ phần Chứng khoán LPS — Chi nhánh Hà Nội",
                        "diacritic_check", VN_DIACRITIC_PANGRAM,
                        "sum_assured_formatted", "3.000.000.000 VNĐ",
                        "sum_assured_words", "Ba tỷ đồng",
                        "appendices", appendices))
                .tables(Map.of("benefits", longBenefits))
                .images(Map.of(
                        "logo", DocumentModel.ImageAsset.builder().bytes(logoPng).format("PNG").widthPx(logoDim[0]).heightPx(logoDim[1]).build(),
                        "signature", DocumentModel.ImageAsset.builder().bytes(signaturePng).format("PNG").widthPx(sigDim[0]).heightPx(sigDim[1]).build(),
                        "companySeal", DocumentModel.ImageAsset.builder().bytes(sealJpg).format("JPEG").widthPx(sealDim[0]).heightPx(sealDim[1]).build()))
                .build();

        byte[] docx = renderer.render(model);
        byte[] pdf = pdfConverter.convertDocxToPdf(docx, "golden_01_a4_portrait_long_contract.docx");
        int pages = pdfValidator.validateAndCountPages(pdf);
        assertTrue(pages >= 2, "Hợp đồng dài 15 quyền lợi + phụ lục ngắt trang phải có ít nhất 2 trang, thực tế=" + pages);
        Files.write(GOLDEN_DIR.resolve("golden_01_a4_portrait_long_contract.pdf"), pdf);

        try (PDDocument pd = Loader.loadPDF(pdf)) {
            PDRectangle box = pd.getPage(0).getMediaBox();
            assertTrue(box.getHeight() > box.getWidth(), "Golden 01 phải là trang đứng Portrait");
            assertEquals(595f, box.getWidth(), 5f, "Chiều rộng trang A4 Portrait phải ~595pt");
            assertEquals(842f, box.getHeight(), 5f, "Chiều cao trang A4 Portrait phải ~842pt");

            String fullText = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertTrue(fullText.contains("CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM"));
            assertTrue(fullText.contains("Quyền lợi bảo hiểm mở rộng số 15"));
            assertTrue(fullText.contains("Phụ lục PL-05"));
            assertTrue(fullText.contains("Trang 1 / " + pages) || fullText.contains("Trang 1/" + pages),
                    "Footer phải hiển thị đúng số trang động");
            assertFalse(fullText.contains("{{"));

            if (windowsTimesFontMounted) {
                Set<String> embeddedFonts = collectEmbeddedFontNames(pd);
                assertTrue(embeddedFonts.stream().anyMatch(f -> f.toLowerCase(Locale.ROOT).contains("times")),
                        "PDF phải nhúng font Times New Roman đã mount, thực tế=" + embeddedFonts);
            }
            renderAndVerifyAllPagesNonBlank(pd, "golden_01_a4_portrait");
        }
    }

    @Test
    void golden02_a4LandscapeWideFinancialTableFidelity() throws Exception {
        byte[] tplBytes = createA4LandscapeWideTableTemplate();
        String sha = S3DocumentStorageAdapter.sha256Hex(tplBytes);
        lenient().when(storagePort.getBytes("templates/golden/a4_landscape.docx")).thenReturn(tplBytes);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            rows.add(Map.of(
                    "stt", String.valueOf(i),
                    "code", "QL-2026-0" + i,
                    "name", "Hạng mục chi trả bảo hiểm ngang số " + i,
                    "limit", (i * 250) + ".000.000 VNĐ",
                    "copay", "0%",
                    "note", "Áp dụng toàn quốc tại hệ thống bệnh viện liên kết"));
        }

        DocumentModel model = DocumentModel.builder()
                .documentId("GOLDEN-02").documentNo("BK-TC-2026-G02").docTypeCode("INSURANCE_CONTRACT")
                .templateS3Key("templates/golden/a4_landscape.docx").templateChecksumSha256(sha)
                .variables(Map.of("document_no", "BK-TC-2026-G02", "customer_name", "Nguyễn Văn Ngang"))
                .tables(Map.of("schedule", rows))
                .images(Map.of("logo", DocumentModel.ImageAsset.builder().bytes(logoPng).format("PNG").widthPx(120).heightPx(40).build()))
                .build();

        byte[] docx = renderer.render(model);
        byte[] pdf = pdfConverter.convertDocxToPdf(docx, "golden_02_a4_landscape_wide_table.docx");
        assertTrue(pdfValidator.validateAndCountPages(pdf) >= 1);
        Files.write(GOLDEN_DIR.resolve("golden_02_a4_landscape_wide_table.pdf"), pdf);

        try (PDDocument pd = Loader.loadPDF(pdf)) {
            PDRectangle box = pd.getPage(0).getMediaBox();
            assertTrue(box.getWidth() > box.getHeight(), "Golden 02 phải là trang ngang Landscape");
            assertEquals(842f, box.getWidth(), 5f, "Chiều rộng trang A4 Landscape phải ~842pt");
            assertEquals(595f, box.getHeight(), 5f, "Chiều cao trang A4 Landscape phải ~595pt");

            String text = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertTrue(text.contains("Hạng mục chi trả bảo hiểm ngang số 8"));
            assertFalse(text.contains("{{"));
            renderAndVerifyAllPagesNonBlank(pd, "golden_02_a4_landscape");
        }
    }

    @Test
    void golden03_letterPortraitMarginContractWithAllThreeImageAssets() throws Exception {
        byte[] tplBytes = createLetterPortraitMarginTemplate();
        String sha = S3DocumentStorageAdapter.sha256Hex(tplBytes);
        lenient().when(storagePort.getBytes("templates/golden/letter_portrait.docx")).thenReturn(tplBytes);

        DocumentModel model = DocumentModel.builder()
                .documentId("GOLDEN-03").documentNo("HD-KQ-2026-G03").docTypeCode("MARGIN_CONTRACT")
                .templateS3Key("templates/golden/letter_portrait.docx").templateChecksumSha256(sha)
                .variables(Map.of(
                        "document_no", "HD-KQ-2026-G03",
                        "holder_name", "Trịnh Văn Quang",
                        "credit_limit_vnd", "2.500.000.000 VNĐ",
                        "credit_limit_words", "Hai tỷ năm trăm triệu đồng"))
                .tables(Map.of("securities", List.of(
                        Map.of("stt", "1", "symbol", "VNM", "rate", "50%"),
                        Map.of("stt", "2", "symbol", "FPT", "rate", "50%"),
                        Map.of("stt", "3", "symbol", "VCB", "rate", "50%"))))
                .images(Map.of(
                        "logo", DocumentModel.ImageAsset.builder().bytes(logoPng).format("PNG").widthPx(120).heightPx(40).build(),
                        "signature", DocumentModel.ImageAsset.builder().bytes(signaturePng).format("PNG").widthPx(150).heightPx(50).build(),
                        "companySeal", DocumentModel.ImageAsset.builder().bytes(sealJpg).format("JPEG").widthPx(80).heightPx(80).build()))
                .build();

        byte[] docx = renderer.render(model);
        byte[] pdf = pdfConverter.convertDocxToPdf(docx, "golden_03_letter_portrait_margin.docx");
        assertTrue(pdfValidator.validateAndCountPages(pdf) >= 1);
        Files.write(GOLDEN_DIR.resolve("golden_03_letter_portrait_margin.pdf"), pdf);

        try (PDDocument pd = Loader.loadPDF(pdf)) {
            PDRectangle box = pd.getPage(0).getMediaBox();
            assertEquals(612f, box.getWidth(), 5f, "Chiều rộng trang Letter phải ~612pt");
            assertEquals(792f, box.getHeight(), 5f, "Chiều cao trang Letter phải ~792pt");

            String text = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertTrue(text.contains("Trịnh Văn Quang"));
            assertTrue(text.contains("Hai tỷ năm trăm triệu đồng"));
            assertTrue(text.contains("VCB"));
            assertFalse(text.contains("{{"));
            renderAndVerifyAllPagesNonBlank(pd, "golden_03_letter_portrait");
        }
    }

    // --- TEMPLATE BUILDERS WITH EXPLICIT PAGE SETUP, VIETNAMESE FONT & PAGE NUMBERS ---

    private byte[] createA4PortraitLongContractTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            configurePageSize(doc, 11906, 16838, STPageOrientation.PORTRAIT); // A4 Portrait
            addHeaderWithLogo(doc, "{{@logo}}   HỢP ĐỒNG BẢO HIỂM CHUẨN — {{document_no}}");
            addFooterWithPageNumbers(doc, "Số HĐ: {{document_no}} | Trang ");

            addVnParagraph(doc, "HỢP ĐỒNG BẢO HIỂM NGÂN HÀNG — {{document_no}}", true, 14, ParagraphAlignment.CENTER, false);
            addVnParagraph(doc, "{{diacritic_check}}", false, 11, ParagraphAlignment.LEFT, false);
            addVnParagraph(doc, "Bên mua bảo hiểm: {{customer_name}}", true, 11, ParagraphAlignment.LEFT, false);
            addVnParagraph(doc, "Số tiền bảo hiểm: {{sum_assured_formatted}} (Bằng chữ: {{sum_assured_words}}).", false, 11, ParagraphAlignment.LEFT, false);
            addVnParagraph(doc, "1. BẢNG QUYỀN LỢI CHI TIẾT (TRÀN TRANG TỰ LẶP TIÊU ĐỀ BẢNG)", true, 12, ParagraphAlignment.LEFT, false);

            XWPFTable tbl = doc.createTable(2, 4);
            // Bật tblHeader để dòng tiêu đề tự lặp lại khi bảng tràn sang trang mới
            tbl.getRow(0).setRepeatHeader(true);
            setCellTextVn(tbl.getRow(0).getCell(0), "STT", true);
            setCellTextVn(tbl.getRow(0).getCell(1), "Nội dung quyền lợi bảo hiểm", true);
            setCellTextVn(tbl.getRow(0).getCell(2), "Hạn mức chi trả", true);
            setCellTextVn(tbl.getRow(0).getCell(3), "Thời gian chờ{{benefits}}", true);
            setCellTextVn(tbl.getRow(1).getCell(0), "[stt]", false);
            setCellTextVn(tbl.getRow(1).getCell(1), "[name]", false);
            setCellTextVn(tbl.getRow(1).getCell(2), "[limit]", false);
            setCellTextVn(tbl.getRow(1).getCell(3), "[waiting_period]", false);

            // Ngắt trang chủ động sang Phụ lục
            addVnParagraph(doc, "2. PHỤ LỤC ĐÍNH KÈM HỢP ĐỒNG", true, 12, ParagraphAlignment.LEFT, true);
            addVnParagraph(doc, "{{?appendices}}Phụ lục {{code}} — {{title}}: {{summary}}{{/appendices}}", false, 11, ParagraphAlignment.LEFT, false);

            // Khối chữ ký + con dấu 2 cột
            addVnParagraph(doc, "3. XÁC NHẬN CHỮ KÝ & CON DẤU", true, 12, ParagraphAlignment.LEFT, false);
            XWPFTable signTbl = doc.createTable(2, 2);
            setCellTextVn(signTbl.getRow(0).getCell(0), "ĐẠI DIỆN NGÂN HÀNG (CON DẤU)", true);
            setCellTextVn(signTbl.getRow(0).getCell(1), "ĐẠI DIỆN KHÁCH HÀNG (CHỮ KÝ)", true);
            setCellTextVn(signTbl.getRow(1).getCell(0), "{{@companySeal}}", false);
            setCellTextVn(signTbl.getRow(1).getCell(1), "{{@signature}}", false);

            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private byte[] createA4LandscapeWideTableTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            configurePageSize(doc, 16838, 11906, STPageOrientation.LANDSCAPE); // A4 Landscape
            addHeaderWithLogo(doc, "{{@logo}}   BẢNG KÊ TÀI CHÍNH KHỔ NGANG — {{document_no}}");
            addFooterWithPageNumbers(doc, "Bảng kê {{document_no}} | Trang ");

            addVnParagraph(doc, "BẢNG KÊ QUYỀN LỢI TÀI CHÍNH — KHÁCH HÀNG: {{customer_name}}", true, 13, ParagraphAlignment.CENTER, false);
            XWPFTable tbl = doc.createTable(2, 6);
            tbl.getRow(0).setRepeatHeader(true);
            setCellTextVn(tbl.getRow(0).getCell(0), "STT", true);
            setCellTextVn(tbl.getRow(0).getCell(1), "Mã quyền lợi", true);
            setCellTextVn(tbl.getRow(0).getCell(2), "Tên hạng mục", true);
            setCellTextVn(tbl.getRow(0).getCell(3), "Hạn mức", true);
            setCellTextVn(tbl.getRow(0).getCell(4), "Đồng chi trả", true);
            setCellTextVn(tbl.getRow(0).getCell(5), "Ghi chú{{schedule}}", true);
            setCellTextVn(tbl.getRow(1).getCell(0), "[stt]", false);
            setCellTextVn(tbl.getRow(1).getCell(1), "[code]", false);
            setCellTextVn(tbl.getRow(1).getCell(2), "[name]", false);
            setCellTextVn(tbl.getRow(1).getCell(3), "[limit]", false);
            setCellTextVn(tbl.getRow(1).getCell(4), "[copay]", false);
            setCellTextVn(tbl.getRow(1).getCell(5), "[note]", false);

            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private byte[] createLetterPortraitMarginTemplate() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            configurePageSize(doc, 12240, 15840, STPageOrientation.PORTRAIT); // US Letter Portrait
            addHeaderWithLogo(doc, "{{@logo}}   HỢP ĐỒNG GIAO DỊCH KÝ QUỸ — {{document_no}}");
            addFooterWithPageNumbers(doc, "Letter {{document_no}} | Trang ");

            addVnParagraph(doc, "HỢP ĐỒNG GIAO DỊCH KÝ QUỸ CHỨNG KHOÁN", true, 14, ParagraphAlignment.CENTER, false);
            addVnParagraph(doc, "Chủ tài khoản: {{holder_name}} | Hạn mức: {{credit_limit_vnd}} ({{credit_limit_words}})", false, 11, ParagraphAlignment.LEFT, false);
            XWPFTable tbl = doc.createTable(2, 3);
            setCellTextVn(tbl.getRow(0).getCell(0), "STT", true);
            setCellTextVn(tbl.getRow(0).getCell(1), "Mã CK", true);
            setCellTextVn(tbl.getRow(0).getCell(2), "Tỷ lệ ký quỹ{{securities}}", true);
            setCellTextVn(tbl.getRow(1).getCell(0), "[stt]", false);
            setCellTextVn(tbl.getRow(1).getCell(1), "[symbol]", false);
            setCellTextVn(tbl.getRow(1).getCell(2), "[rate]", false);

            addVnParagraph(doc, "Chữ ký khách hàng: {{@signature}}    Con dấu: {{@companySeal}}", false, 11, ParagraphAlignment.LEFT, false);
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private void configurePageSize(XWPFDocument doc, long widthTwips, long heightTwips, STPageOrientation.Enum orientation) {
        CTSectPr sectPr = doc.getDocument().getBody().isSetSectPr()
                ? doc.getDocument().getBody().getSectPr()
                : doc.getDocument().getBody().addNewSectPr();
        CTPageSz pageSz = sectPr.isSetPgSz() ? sectPr.getPgSz() : sectPr.addNewPgSz();
        pageSz.setW(BigInteger.valueOf(widthTwips));
        pageSz.setH(BigInteger.valueOf(heightTwips));
        pageSz.setOrient(orientation);
    }

    private void addHeaderWithLogo(XWPFDocument doc, String text) {
        XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
        XWPFRun run = header.createParagraph().createRun();
        run.setFontFamily(VN_FONT);
        run.setFontSize(10);
        run.setText(text);
    }

    private void addFooterWithPageNumbers(XWPFDocument doc, String prefix) {
        XWPFFooter footer = doc.createFooter(HeaderFooterType.DEFAULT);
        XWPFParagraph p = footer.createParagraph();
        p.setAlignment(ParagraphAlignment.RIGHT);
        XWPFRun r1 = p.createRun();
        r1.setFontFamily(VN_FONT);
        r1.setFontSize(9);
        r1.setText(prefix);
        addSimpleField(p, "PAGE");
        XWPFRun r2 = p.createRun();
        r2.setFontFamily(VN_FONT);
        r2.setFontSize(9);
        r2.setText(" / ");
        addSimpleField(p, "NUMPAGES");
    }

    private void addSimpleField(XWPFParagraph p, String instr) {
        CTSimpleField fld = p.getCTP().addNewFldSimple();
        fld.setInstr(instr);
    }

    private void addVnParagraph(XWPFDocument doc, String text, boolean bold, int fontSize, ParagraphAlignment align, boolean pageBreakBefore) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(align);
        if (pageBreakBefore) {
            p.setPageBreak(true);
        }
        XWPFRun r = p.createRun();
        r.setFontFamily(VN_FONT);
        r.setFontSize(fontSize);
        r.setBold(bold);
        r.setText(text);
    }

    private void setCellTextVn(XWPFTableCell cell, String text, boolean bold) {
        XWPFParagraph p = cell.getParagraphs().get(0);
        XWPFRun r = p.createRun();
        r.setFontFamily(VN_FONT);
        r.setFontSize(10);
        r.setBold(bold);
        r.setText(text);
    }

    private Set<String> collectEmbeddedFontNames(PDDocument pd) throws Exception {
        Set<String> fonts = new LinkedHashSet<>();
        for (PDPage page : pd.getPages()) {
            PDResources res = page.getResources();
            if (res == null) continue;
            for (COSName fontName : res.getFontNames()) {
                PDFont f = res.getFont(fontName);
                if (f != null && f.getName() != null) {
                    fonts.add(f.getName());
                }
            }
        }
        return fonts;
    }

    private void renderAndVerifyAllPagesNonBlank(PDDocument pd, String prefix) throws Exception {
        PDFRenderer pdfRenderer = new PDFRenderer(pd);
        for (int i = 0; i < pd.getNumberOfPages(); i++) {
            BufferedImage img = pdfRenderer.renderImageWithDPI(i, 150);
            Path out = GOLDEN_DIR.resolve(prefix + "_page" + (i + 1) + ".png");
            ImageIO.write(img, "png", out.toFile());
            int nonWhite = countNonWhitePixels(img);
            assertTrue(nonWhite > 1000, "Trang " + (i + 1) + " của " + prefix + " bị trắng bất thường (nonWhite=" + nonWhite + ")");
        }
    }

    private int countNonWhitePixels(BufferedImage img) {
        int count = 0;
        for (int y = 0; y < img.getHeight(); y += 2) {
            for (int x = 0; x < img.getWidth(); x += 2) {
                if ((img.getRGB(x, y) & 0x00FFFFFF) != 0x00FFFFFF) count++;
            }
        }
        return count;
    }

    private byte[] createSampleImage(int w, int h, String fmt, Color bg, String label) throws Exception {
        BufferedImage img = new BufferedImage(w, h, "jpg".equals(fmt) ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(bg);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 16));
        g.drawString(label, 12, h / 2 + 6);
        g.dispose();
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            ImageIO.write(img, fmt, bos);
            return bos.toByteArray();
        }
    }
}
