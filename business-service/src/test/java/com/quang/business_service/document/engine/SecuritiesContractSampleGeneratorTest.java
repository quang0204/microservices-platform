package com.quang.business_service.document.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quang.business_service.config.GotenbergConverter;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.GotenbergPdfConverterAdapter;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
import org.junit.jupiter.api.BeforeAll;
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
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.lenient;

// Sinh bộ Hợp đồng Mở tài khoản Giao dịch Chứng khoán & Giao dịch Ký quỹ (Margin) chuẩn thực tế Việt Nam
// chạy 100% qua Generic Engine (DECLARATIVE_V1) + Gotenberg 8 (Times New Roman) và lưu bền vững tại samples/securities-contract/
@Testcontainers
@ExtendWith(MockitoExtension.class)
class SecuritiesContractSampleGeneratorTest {

    private static final Path SAMPLES_DIR = Path.of("samples", "securities-contract");
    private static final String VN_FONT = "Times New Roman";
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    @Container
    static final GenericContainer<?> GOTENBERG = createGotenbergWithTimesFont();

    @Mock DocumentStoragePort storagePort;

    private static GotenbergPdfConverterAdapter pdfConverter;
    private static Map<String, Object> ruleConfig;

    private static GenericContainer<?> createGotenbergWithTimesFont() {
        GenericContainer<?> c = new GenericContainer<>("gotenberg/gotenberg:8")
                .withExposedPorts(3000)
                .waitingFor(Wait.forHttp("/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(60)));
        Path winFonts = Path.of("C:\\Windows\\Fonts");
        for (String f : List.of("times.ttf", "timesbd.ttf", "timesi.ttf", "timesbi.ttf")) {
            Path p = winFonts.resolve(f);
            if (Files.exists(p)) {
                c.withFileSystemBind(p.toString(), "/usr/local/share/fonts/bank-vn/" + f, BindMode.READ_ONLY);
            }
        }
        return c;
    }

    @BeforeAll
    static void init() throws Exception {
        Files.createDirectories(SAMPLES_DIR);
        try (InputStream is = SecuritiesContractSampleGeneratorTest.class
                .getResourceAsStream("/templates/securities-margin-rule-config.json")) {
            assertNotNull(is);
            ruleConfig = MAPPER.readValue(is, new TypeReference<>() {});
        }
        GotenbergConverter converter = new GotenbergConverter();
        ReflectionTestUtils.setField(converter, "baseUrl",
                "http://" + GOTENBERG.getHost() + ":" + GOTENBERG.getMappedPort(3000));
        pdfConverter = new GotenbergPdfConverterAdapter(converter);
    }

    @Test
    void generateRealisticVietnameseSecuritiesContractsForVipAndStandardInvestors() throws Exception {
        byte[] templateBytes = createVietnameseSecuritiesMasterDocx();
        Files.write(SAMPLES_DIR.resolve("hop-dong-chung-khoan-template.docx"), templateBytes);

        String tplSha = S3DocumentStorageAdapter.sha256Hex(templateBytes);
        lenient().when(storagePort.getBytes("templates/SECURITIES_MARGIN/v1/master.docx")).thenReturn(templateBytes);

        SafeRuleEvaluator safeEval = new SafeRuleEvaluator();
        safeEval.validateTemplateConfig(ruleConfig);
        GenericDocumentDataResolver resolver = new GenericDocumentDataResolver();
        DeclarativeRuleEvaluator ruleEvaluator = new DeclarativeRuleEvaluator(safeEval);
        PoiTlDocxRenderer renderer = new PoiTlDocxRenderer(storagePort);

        byte[] logoPng = createLogoPng();
        byte[] sigPng = createSignaturePng("Nguyen Van An");
        byte[] sealPng = createCompanySealPng();

        List<Map<String, Object>> marginList = List.of(
                Map.of("symbol", "VCB", "exchange", "HOSE", "initial_rate", "50%", "ceiling_price", "105.000 VNĐ"),
                Map.of("symbol", "FPT", "exchange", "HOSE", "initial_rate", "50%", "ceiling_price", "145.000 VNĐ"),
                Map.of("symbol", "VNM", "exchange", "HOSE", "initial_rate", "50%", "ceiling_price", "78.000 VNĐ"),
                Map.of("symbol", "HPG", "exchange", "HOSE", "initial_rate", "50%", "ceiling_price", "32.000 VNĐ"),
                Map.of("symbol", "SSI", "exchange", "HOSE", "initial_rate", "50%", "ceiling_price", "36.000 VNĐ"),
                Map.of("symbol", "MBB", "exchange", "HOSE", "initial_rate", "50%", "ceiling_price", "29.000 VNĐ"));

        // 1. Mốc 1: Dưới 100 triệu (50.000.000 VNĐ) -> TIÊU CHUẨN, không Margin, phí 0,25%
        generateAndExport("hop-dong-01-duoi-100tr-50tr", "HDMTK-2026/LPS/000050",
                buildInvestorInput(50_000_000L, "012C000050", "TRẦN VĂN MINH", "036195001111", List.of()),
                resolver, ruleEvaluator, renderer, tplSha, logoPng, createSignaturePng("Tran Van Minh"), sealPng,
                "PHÂN HẠNG TIÊU CHUẨN (< 100 TRIỆU)", "0,25%", false, false);

        // 2. Mốc 2: Từ 100 triệu đến dưới 500 triệu (300.000.000 VNĐ) -> BẠC (SILVER), Margin 11,5%, phí 0,20%
        generateAndExport("hop-dong-02-duoi-500tr-300tr", "HDMTK-2026/LPS/000300",
                buildInvestorInput(300_000_000L, "012C000300", "LÊ THỊ HƯƠNG", "001192002222", marginList.subList(0, 3)),
                resolver, ruleEvaluator, renderer, tplSha, logoPng, createSignaturePng("Le Thi Huong"), sealPng,
                "PHÂN HẠNG BẠC — SILVER", "0,20%", true, false);

        // 3. Mốc 3: Từ 500 triệu đến dưới 1 tỷ (750.000.000 VNĐ) -> VÀNG (GOLD), Margin 10,5%, phí 0,15%
        generateAndExport("hop-dong-03-duoi-1ty-750tr", "HDMTK-2026/LPS/000750",
                buildInvestorInput(750_000_000L, "012C000750", "PHẠM QUỐC BẢO", "001089003333", marginList.subList(0, 4)),
                resolver, ruleEvaluator, renderer, tplSha, logoPng, createSignaturePng("Pham Quoc Bao"), sealPng,
                "PHÂN HẠNG VÀNG — GOLD", "0,15%", true, false);

        // 4. Mốc 4: Từ 1 tỷ trở lên (2.500.000.000 VNĐ) -> KIM CƯƠNG (DIAMOND VIP), Margin 9,0%, phí 0,10%, Ủy ban Rủi ro
        generateAndExport("hop-dong-04-tren-1ty-2ty5", "HDMTK-2026/LPS/002500",
                buildInvestorInput(2_500_000_000L, "012C886868", "NGUYỄN VĂN AN", "001088012345", marginList),
                resolver, ruleEvaluator, renderer, tplSha, logoPng, sigPng, sealPng,
                "PHÂN HẠNG KIM CƯƠNG — DIAMOND VIP", "0,10%", true, true);
    }

    private Map<String, Object> buildInvestorInput(
            long amount, String accountNo, String fullName, String idNo, List<Map<String, Object>> marginSecurities) {
        return Map.ofEntries(
                Map.entry("amount", amount),
                Map.entry("accountNo", accountNo),
                Map.entry("effectiveDate", "2026-12-21"),
                Map.entry("investor", Map.ofEntries(
                        Map.entry("fullName", fullName),
                        Map.entry("idNumber", idNo),
                        Map.entry("idIssueDate", "15/05/2021"),
                        Map.entry("idIssuePlace", "Cục Cảnh sát QLHC về TTXH"),
                        Map.entry("address", "Số 28 Lý Thường Kiệt, Quận Hoàn Kiếm, TP. Hà Nội"),
                        Map.entry("phone", "0909 886 868"),
                        Map.entry("email", "nhadautu@lps.vn"),
                        Map.entry("bankAccount", "19036888868688"),
                        Map.entry("bankName", "Ngân hàng TMCP Kỹ Thương Việt Nam (Techcombank) — CN Hà Nội"))),
                Map.entry("marginSecurities", marginSecurities));
    }

    private void generateAndExport(
            String baseName, String docNo, Map<String, Object> input,
            GenericDocumentDataResolver resolver, DeclarativeRuleEvaluator ruleEvaluator, PoiTlDocxRenderer renderer,
            String tplSha, byte[] logoPng, byte[] sigPng, byte[] sealPng,
            String expectedTier, String expectedFee, boolean expectedMargin, boolean exportPng) throws Exception {
        ResolvedBusinessData resolved = resolver.resolve("SECURITIES_MARGIN", docNo, "u-sample", input, ruleConfig);
        RuleEvaluationResult ruleRes = ruleEvaluator.evaluate(resolved, ruleConfig);

        Map<String, Object> vars = new LinkedHashMap<>(resolved.getNormalizedFields());
        vars.putAll(ruleRes.getDerivedVariables());
        vars.put("document_no", docNo);

        byte[] docx = renderer.render(DocumentModel.builder()
                .documentId(docNo).documentNo(docNo).docTypeCode("SECURITIES_MARGIN")
                .templateS3Key("templates/SECURITIES_MARGIN/v1/master.docx").templateChecksumSha256(tplSha)
                .variables(vars).tables(resolved.getTables())
                .images(Map.of(
                        "logo", DocumentModel.ImageAsset.builder().bytes(logoPng).format("PNG").widthPx(125).heightPx(38).build(),
                        "signature", DocumentModel.ImageAsset.builder().bytes(sigPng).format("PNG").widthPx(140).heightPx(48).build(),
                        "companySeal", DocumentModel.ImageAsset.builder().bytes(sealPng).format("PNG").widthPx(92).heightPx(92).build()))
                .build());

        Files.write(SAMPLES_DIR.resolve(baseName + ".docx"), docx);
        byte[] pdf = pdfConverter.convertDocxToPdf(docx, baseName + ".docx");
        Files.write(SAMPLES_DIR.resolve(baseName + ".pdf"), pdf);

        try (PDDocument pd = Loader.loadPDF(pdf)) {
            assertTrue(pd.getNumberOfPages() >= 2);
            String text = new PDFTextStripper().getText(pd).replaceAll("\\s+", " ");
            assertFalse(text.contains("{{"), "Không được sót placeholder trong " + baseName);
            assertTrue(text.contains(expectedTier), "Thiếu hạng " + expectedTier + " trong " + baseName);
            assertTrue(text.contains(expectedFee), "Thiếu biểu phí " + expectedFee + " trong " + baseName);
            assertEquals(expectedMargin, text.contains("Tỷ lệ quản trị rủi ro tài khoản ký quỹ"));
            if (exportPng) {
                PDFRenderer pr = new PDFRenderer(pd);
                for (int i = 0; i < pd.getNumberOfPages(); i++) {
                    BufferedImage img = pr.renderImageWithDPI(i, 150);
                    ImageIO.write(img, "png", SAMPLES_DIR.resolve(baseName + "_page" + (i + 1) + ".png").toFile());
                }
            }
        }
    }

    private byte[] createVietnameseSecuritiesMasterDocx() throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            // A4 Portrait + lề chuẩn hợp đồng Việt Nam (Top/Bottom 2cm, Left 2.5cm, Right 2cm)
            CTSectPr sectPr = doc.getDocument().getBody().addNewSectPr();
            CTPageSz pgSz = sectPr.addNewPgSz();
            pgSz.setW(BigInteger.valueOf(11906));
            pgSz.setH(BigInteger.valueOf(16838));
            CTPageMar mar = sectPr.addNewPgMar();
            mar.setTop(BigInteger.valueOf(1134));
            mar.setBottom(BigInteger.valueOf(1134));
            mar.setLeft(BigInteger.valueOf(1418));
            mar.setRight(BigInteger.valueOf(1134));

            // Header: Logo Công ty Chứng khoán + Số hợp đồng
            XWPFHeader header = doc.createHeader(HeaderFooterType.DEFAULT);
            XWPFParagraph hp = header.createParagraph();
            XWPFRun hr = hp.createRun();
            hr.setFontFamily(VN_FONT);
            hr.setFontSize(9);
            hr.setText("{{@logo}}     CÔNG TY CỔ PHẦN CHỨNG KHOÁN LPS (LPBS) | Số HĐ: {{document_no}}");

            // Footer: Trang X / Y
            XWPFFooter footer = doc.createFooter(HeaderFooterType.DEFAULT);
            XWPFParagraph fp = footer.createParagraph();
            fp.setAlignment(ParagraphAlignment.RIGHT);
            addRun(fp, "Hợp đồng mở tài khoản giao dịch chứng khoán — Số TK: {{account_no}} | Trang ", false, 9);
            fp.getCTP().addNewFldSimple().setInstr("PAGE");
            addRun(fp, " / ", false, 9);
            fp.getCTP().addNewFldSimple().setInstr("NUMPAGES");

            // Quốc hiệu & Tiêu ngữ chuẩn pháp lý Việt Nam
            addPara(doc, "CỘNG HÒA XÃ HỘI CHỦ NGHĨA VIỆT NAM", true, 12, ParagraphAlignment.CENTER, 0, 20);
            addPara(doc, "Độc lập - Tự do - Hạnh phúc", true, 12, ParagraphAlignment.CENTER, 0, 60);
            addPara(doc, "─────────────", false, 11, ParagraphAlignment.CENTER, 0, 120);

            addPara(doc, "HỢP ĐỒNG MỞ TÀI KHOẢN GIAO DỊCH CHỨNG KHOÁN", true, 15, ParagraphAlignment.CENTER, 40, 40);
            addPara(doc, "{{?has_margin}}VÀ THỎA THUẬN GIAO DỊCH KÝ QUỸ (MARGIN){{/has_margin}}", true, 12, ParagraphAlignment.CENTER, 0, 40);
            addPara(doc, "Số: {{document_no}}  |  Số tài khoản lưu ký: {{account_no}}  |  Phân hạng: {{tier_label}}", false, 10, ParagraphAlignment.CENTER, 0, 120);

            // Căn cứ pháp lý
            addPara(doc, "- Căn cứ Bộ luật Dân sự số 91/2015/QH13 ngày 24/11/2015;", false, 10, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "- Căn cứ Luật Chứng khoán số 54/2019/QH14 ngày 26/11/2019 và các văn bản hướng dẫn thi hành;", false, 10, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "- Căn cứ Thông tư số 120/2020/TT-BTC ngày 31/12/2020 của Bộ Tài chính quy định giao dịch cổ phiếu niêm yết, đăng ký giao dịch và chứng chỉ quỹ, trái phiếu doanh nghiệp, chứng quyền có bảo đảm;", false, 10, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "- Căn cứ nhu cầu mở tài khoản và khả năng cung cấp dịch vụ của hai Bên.", false, 10, ParagraphAlignment.BOTH, 0, 80);

            addPara(doc, "Hôm nay, ngày {{effective_date}}, tại Trụ sở Công ty Cổ phần Chứng khoán LPS, chúng tôi gồm có:", false, 11, ParagraphAlignment.BOTH, 0, 80);

            // Bên A
            addPara(doc, "BÊN A: CÔNG TY CỔ PHẦN CHỨNG KHOÁN LPS (Gọi tắt là \"Công ty Chứng khoán\")", true, 11, ParagraphAlignment.LEFT, 40, 40);
            addPara(doc, "- Giấy phép thành lập và hoạt động số: 128/GP-UBCK do Ủy ban Chứng khoán Nhà nước cấp.", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Trụ sở chính: Tầng 12, Tòa nhà LPS Tower, 198 Trần Quang Khải, Quận Hoàn Kiếm, TP. Hà Nội.", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Mã số doanh nghiệp: 0102345678  |  Điện thoại: (024) 3939 8888  |  Website: https://lps.com.vn", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Đại diện theo pháp luật: Ông TRẦN QUANG HUY  —  Chức vụ: Tổng Giám đốc.", false, 11, ParagraphAlignment.LEFT, 0, 80);

            // Bên B
            addPara(doc, "BÊN B: NHÀ ĐẦU TƯ / KHÁCH HÀNG ({{tier_label}})", true, 11, ParagraphAlignment.LEFT, 40, 40);
            addPara(doc, "- Họ và tên: {{investor.full_name}}", true, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Số CCCD/CMND: {{investor.id_number}}   |   Ngày cấp: {{investor.id_issue_date}}   |   Nơi cấp: {{investor.id_issue_place}}", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Địa chỉ liên hệ: {{investor.address}}", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Điện thoại: {{investor.phone}}   |   Email nhận sao kê & OTP: {{investor.email}}", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Tài khoản ngân hàng thụ hưởng: {{investor.bank_account}} tại {{investor.bank_name}}", false, 11, ParagraphAlignment.LEFT, 0, 100);

            // Điều 1
            addPara(doc, "ĐIỀU 1. MỞ TÀI KHOẢN VÀ PHẠM VI DỊCH VỤ", true, 11, ParagraphAlignment.LEFT, 60, 40);
            addPara(doc, "1.1. Bên A đồng ý mở cho Bên B Tài khoản giao dịch chứng khoán số {{account_no}} (bao gồm Tiểu khoản thường đuôi 1 và Tiểu khoản ký quỹ đuôi 6 nếu đăng ký) để thực hiện giao dịch mua, bán, lưu ký, thanh toán bù trừ chứng khoán trên Sở Giao dịch Chứng khoán Việt Nam (VNX/HOSE/HNX/UPCoM).", false, 11, ParagraphAlignment.BOTH, 0, 40);
            addPara(doc, "1.2. Bên B được phép đặt lệnh trực tiếp tại quầy, qua điện thoại ghi âm, hoặc qua nền tảng giao dịch trực tuyến LPS Trading Web/Mobile với xác thực hai lớp (Smart OTP/SMS OTP).", false, 11, ParagraphAlignment.BOTH, 0, 60);

            // Điều 2 — Biểu phí & Chính sách tự động theo hạn mức amount
            addPara(doc, "ĐIỀU 2. BIỂU PHÍ DỊCH VỤ VÀ PHÂN HẠNG THEO HẠN MỨC ({{tier_label}})", true, 11, ParagraphAlignment.LEFT, 60, 40);
            addPara(doc, "- Giá trị hạn mức đăng ký: {{amount_vnd}} (Bằng chữ: {{amount_words}}).", true, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "- Phí giao dịch chứng khoán áp dụng: {{brokerage_fee_rate}} / tổng giá trị khớp lệnh  |  Cấp thẩm quyền phê duyệt: {{approval_authority}}.", false, 11, ParagraphAlignment.LEFT, 0, 20);
            addPara(doc, "{{?has_clause_tier_under_100m}}- Chính sách áp dụng: {{clause_tier_under_100m}}{{/has_clause_tier_under_100m}}", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "{{?has_clause_tier_100m_to_500m}}- Chính sách áp dụng: {{clause_tier_100m_to_500m}}{{/has_clause_tier_100m_to_500m}}", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "{{?has_clause_tier_500m_to_1b}}- Chính sách áp dụng: {{clause_tier_500m_to_1b}}{{/has_clause_tier_500m_to_1b}}", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "{{?has_clause_tier_over_1b}}- Chính sách áp dụng: {{clause_tier_over_1b}}{{/has_clause_tier_over_1b}}", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "{{?requires_committee_approval}}ĐIỀU KHOẢN THẨM ĐỊNH RỦI RO CẤP CAO (HẠN MỨC ≥ 1 TỶ ĐỒNG): Hợp đồng này bắt buộc trải qua bước kiểm duyệt độc lập (Maker–Checker) và phê duyệt bổ sung của Ủy ban Quản trị Rủi ro trước khi giải ngân hạn mức ký quỹ.{{/requires_committee_approval}}", true, 11, ParagraphAlignment.BOTH, 20, 40);

            // Điều 3 — Giao dịch ký quỹ (Margin) — chỉ hiện chi tiết khi has_margin=true (amount >= 100 triệu)
            addPara(doc, "ĐIỀU 3. THỎA THUẬN GIAO DỊCH KÝ QUỸ (MARGIN)", true, 11, ParagraphAlignment.LEFT, 60, 40);
            addPara(doc, "{{?no_margin}}Do giá trị đăng ký dưới 100.000.000 VNĐ, tài khoản {{account_no}} chỉ kích hoạt giao dịch tiền mặt (Tiểu khoản thường đuôi 1) và chưa áp dụng Giao dịch ký quỹ (Margin). Khi nâng hạn mức từ 100 triệu đồng trở lên, hệ thống sẽ tự động bổ sung điều khoản ký quỹ.{{/no_margin}}", false, 11, ParagraphAlignment.BOTH, 0, 40);

            addPara(doc, "{{?has_margin}}3.1. Hạn mức cho vay giao dịch ký quỹ tối đa được cấp: {{amount_vnd}} (Bằng chữ: {{amount_words}}).{{/has_margin}}", true, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "{{?has_margin}}3.2. Lãi suất cho vay ký quỹ: {{margin_interest_rate}} (tính theo số dư nợ thực tế từng ngày; kỳ hạn mỗi khoản vay 90 ngày, tự động gia hạn nếu đáp ứng điều kiện quản trị rủi ro).{{/has_margin}}", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "{{?has_margin}}3.3. Tỷ lệ quản trị rủi ro tài khoản ký quỹ: Tỷ lệ ký quỹ ban đầu {{initial_margin_ratio}} | Tỷ lệ ký quỹ duy trì (Call Margin) {{maintenance_margin_ratio}} | Tỷ lệ xử lý giải chấp (Force Sell) {{force_sell_ratio}}. Khi tỷ lệ tài khoản xuống dưới ngưỡng Force Sell hoặc quá hạn bổ sung tài sản đảm bảo sau 02 ngày làm việc kể từ thông báo Call Margin, Bên A có toàn quyền bán giải chấp chứng khoán trên tài khoản để thu hồi nợ vay mà không cần sự đồng ý trước của Bên B.{{/has_margin}}", false, 11, ParagraphAlignment.BOTH, 0, 40);

            addPara(doc, "{{?has_margin}}3.4. Danh mục chứng khoán cơ sở áp dụng tỷ lệ cho vay ký quỹ ban đầu ({{margin_security_count}} mã tiêu biểu):{{/has_margin}}", true, 11, ParagraphAlignment.LEFT, 20, 40);
            XWPFTable secTbl = doc.createTable(2, 5);
            secTbl.getRow(0).setRepeatHeader(true);
            setCell(secTbl.getRow(0).getCell(0), "STT", true, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(0).getCell(1), "Mã CK", true, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(0).getCell(2), "Sàn GD", true, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(0).getCell(3), "Tỷ lệ ký quỹ", true, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(0).getCell(4), "Giá chặn cho vay{{marginSecurities}}", true, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(1).getCell(0), "[stt]", false, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(1).getCell(1), "[symbol]", true, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(1).getCell(2), "[exchange]", false, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(1).getCell(3), "[initial_rate]", false, ParagraphAlignment.CENTER);
            setCell(secTbl.getRow(1).getCell(4), "[ceiling_price]", false, ParagraphAlignment.RIGHT);

            // Điều 4 & 5
            addPara(doc, "ĐIỀU 4. QUYỀN, NGHĨA VỤ VÀ CÔNG BỐ RỦI RO", true, 11, ParagraphAlignment.LEFT, 100, 40);
            addPara(doc, "4.1. Bên A cam kết quản lý tách bạch tiền gửi giao dịch chứng khoán và chứng khoán của Bên B khỏi tài sản của Bên A; bảo mật tuyệt đối thông tin tài khoản theo quy định pháp luật.", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "4.2. Bên B xác nhận đã đọc, hiểu rõ các rủi ro đặc thù của thị trường chứng khoán (biến động giá, thanh khoản, rủi ro đòn bẩy ký quỹ và rủi ro kỹ thuật đường truyền) và hoàn toàn chịu trách nhiệm đối với mọi quyết định đầu tư phát sinh trên tài khoản {{account_no}}.", false, 11, ParagraphAlignment.BOTH, 0, 60);

            addPara(doc, "ĐIỀU 5. HIỆU LỰC HỢP ĐỒNG VÀ GIẢI QUYẾT TRANH CHẤP", true, 11, ParagraphAlignment.LEFT, 60, 40);
            addPara(doc, "5.1. Hợp đồng này có hiệu lực kể từ ngày {{effective_date}} và được lập thành 02 (hai) bản chính có giá trị pháp lý như nhau (hoặc bản điện tử ký số có giá trị pháp lý tương đương theo Luật Giao dịch điện tử), mỗi Bên giữ 01 (một) bản.", false, 11, ParagraphAlignment.BOTH, 0, 30);
            addPara(doc, "5.2. Mọi tranh chấp phát sinh từ Hợp đồng được ưu tiên giải quyết thông qua thương lượng; trường hợp không đạt được thỏa thuận trong vòng 30 ngày, mỗi Bên có quyền đưa vụ việc ra Trung tâm Trọng tài Quốc tế Việt Nam (VIAC) hoặc Tòa án nhân dân có thẩm quyền tại TP. Hà Nội giải quyết.", false, 11, ParagraphAlignment.BOTH, 0, 120);

            // Khối chữ ký + con dấu 2 cột không viền
            XWPFTable signTbl = doc.createTable(3, 2);
            signTbl.removeBorders();
            setCell(signTbl.getRow(0).getCell(0), "ĐẠI DIỆN BÊN A\nCÔNG TY CỔ PHẦN CHỨNG KHOÁN LPS\n(Ký, ghi rõ họ tên và đóng dấu)", true, ParagraphAlignment.CENTER);
            setCell(signTbl.getRow(0).getCell(1), "ĐẠI DIỆN BÊN B\nNHÀ ĐẦU TƯ\n(Ký và ghi rõ họ tên)", true, ParagraphAlignment.CENTER);
            setCell(signTbl.getRow(1).getCell(0), "{{@companySeal}}", false, ParagraphAlignment.CENTER);
            setCell(signTbl.getRow(1).getCell(1), "{{@signature}}", false, ParagraphAlignment.CENTER);
            setCell(signTbl.getRow(2).getCell(0), "TRẦN QUANG HUY\nTổng Giám đốc", true, ParagraphAlignment.CENTER);
            setCell(signTbl.getRow(2).getCell(1), "{{investor.full_name}}", true, ParagraphAlignment.CENTER);

            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private void addPara(XWPFDocument doc, String text, boolean bold, int size, ParagraphAlignment align, int spaceBefore, int spaceAfter) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(align);
        p.setSpacingBefore(spaceBefore);
        p.setSpacingAfter(spaceAfter);
        addRun(p, text, bold, size);
    }

    private void addRun(XWPFParagraph p, String text, boolean bold, int size) {
        XWPFRun r = p.createRun();
        r.setFontFamily(VN_FONT);
        r.setFontSize(size);
        r.setBold(bold);
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) r.addBreak();
            r.setText(lines[i]);
        }
    }

    private void setCell(XWPFTableCell cell, String text, boolean bold, ParagraphAlignment align) {
        XWPFParagraph p = cell.getParagraphs().get(0);
        p.setAlignment(align);
        addRun(p, text, bold, 10);
    }

    private byte[] createLogoPng() throws Exception {
        BufferedImage img = new BufferedImage(250, 76, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(12, 56, 102));
        g.fillRoundRect(0, 0, 250, 76, 12, 12);
        g.setColor(new Color(218, 165, 32));
        g.fillRect(14, 16, 8, 44);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 24));
        g.drawString("LPS SECURITIES", 32, 46);
        g.dispose();
        return toPng(img);
    }

    private byte[] createSignaturePng(String name) throws Exception {
        BufferedImage img = new BufferedImage(280, 96, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(20, 42, 130));
        g.setStroke(new BasicStroke(2.5f));
        g.drawArc(20, 25, 90, 40, 10, 170);
        g.drawLine(35, 68, 245, 58);
        g.setFont(new Font("Serif", Font.ITALIC, 26));
        g.drawString(name, 48, 56);
        g.dispose();
        return toPng(img);
    }

    private byte[] createCompanySealPng() throws Exception {
        BufferedImage img = new BufferedImage(184, 184, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(195, 22, 22));
        g.setStroke(new BasicStroke(5f));
        g.drawOval(8, 8, 168, 168);
        g.setStroke(new BasicStroke(2f));
        g.drawOval(22, 22, 140, 140);
        g.setFont(new Font("SansSerif", Font.BOLD, 15));
        g.drawString("CTCP CHUNG KHOAN", 16, 78);
        g.setFont(new Font("SansSerif", Font.BOLD, 24));
        g.drawString("LPS", 68, 108);
        g.setFont(new Font("SansSerif", Font.BOLD, 12));
        g.drawString("MST: 0102345678", 40, 130);
        g.dispose();
        return toPng(img);
    }

    private byte[] toPng(BufferedImage img) throws Exception {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", bos);
            return bos.toByteArray();
        }
    }
}
