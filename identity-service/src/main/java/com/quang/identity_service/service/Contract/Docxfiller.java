package com.quang.identity_service.service.Contract;

import org.apache.poi.xwpf.usermodel.*;
import org.apache.xmlbeans.XmlCursor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTParaRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class Docxfiller {
    public static void fill(Path in, Path out, Map<String,String> data,List<Map<String,String>>tabledata) throws IOException {
        try(InputStream inputStream = Files.newInputStream(in);
            XWPFDocument document = new XWPFDocument(inputStream);
        ){
            processParagraphs(document.getParagraphs(),data);
            prosessTables(document.getTables(),data);
            for (XWPFHeader header : document.getHeaderList()){
                processParagraphs(header.getParagraphs(),data);
                prosessTables(header.getTables(),data);
            }
            for(XWPFFooter footer : document.getFooterList()){
                processParagraphs(footer.getParagraphs(),data);
                prosessTables(footer.getTables(),data);
            }
            if(tabledata!=null&& !tabledata.isEmpty()){
                fillTable(document,tabledata);
            }
            try (OutputStream outputStream = Files.newOutputStream(out)) {
                document.write(outputStream);
            }
        }
    }
    private static void prosessTables(List<XWPFTable> tables, Map<String,String> data)  {
        for (XWPFTable table : tables) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    processParagraphs(cell.getParagraphs(),data);
                    prosessTables(cell.getTables(), data);
                }
            }
        }
    }
    private static void processParagraphs(List<XWPFParagraph>paragraphs,Map<String,String> data)  {
        for(XWPFParagraph paragraph:paragraphs){
            String text = paragraph.getText();
            if(text==null || !text.contains("{{")){
                continue;
            }
            for(XWPFRun run:paragraph.getRuns()){
                String runText = run.getText(0);
                if(runText!=null && runText.contains("{{")){
                    run.setText(replaceAll(runText,data),0);
                }
            }
            String remaining = paragraph.getText();
            List<XWPFRun> runs = paragraph.getRuns();
            if(remaining!=null && remaining.contains("{{") && !runs.isEmpty()){
                String merged = replaceAll(remaining,data);
                runs.get(0).setText(merged,0);
                for(int i= 1;i<runs.size();i++){
                    runs.get(i).setText("",0);
                }
            }
        }
    }
    private static String replaceAll(String text,Map<String,String> data){
        String result = text;
        for(Map.Entry<String,String> entry:data.entrySet()){
            String value = entry.getValue() == null ? "" : entry.getValue();
            result = result.replace("{{"+entry.getKey()+"}}",value);
        }
        return result;
    }
    public static void fillTable(XWPFDocument document,List<Map<String,String>> data)  {
        List<XWPFTable> tables = document.getTables();
        if (tables == null || tables.isEmpty()) {
            throw new IllegalStateException("tables is empty");
        }
        XWPFTable table = tables.get(0);
        fillTable(table,data);

    }

    private static void fillTable(XWPFTable table,List<Map<String,String>> data) {
        XWPFTableRow headerRow = table.getRows().get(0);
        List<String> headers = headerRow.getTableCells().stream()
                .map(cell -> cell.getText().trim()).collect(Collectors.toList());

        boolean hasSampleRow = table.getRows().size() > 1;
        XWPFTableRow templateRow = hasSampleRow ? table.getRows().get(1) : headerRow;
        CTRow templateXml = (CTRow) templateRow.getCtRow().copy(); // chụp lại trước khi thêm dòng

        for(Map<String,String> rowData: data){
            // 1. Nhân bản dòng mẫu (giữ nguyên toàn bộ XML định dạng)
            XWPFTableRow newRow = new XWPFTableRow((CTRow) templateXml.copy(), table);

            // 2. Điền chữ vào TRƯỚC khi add vào bảng
            //    (table.addRow sao chép XML tại thời điểm gọi, sửa sau sẽ không có tác dụng)
            List<XWPFTableCell> cells = newRow.getTableCells();
            for(int colindex=0; colindex<headers.size() && colindex<cells.size(); colindex++){
                String value = rowData.get(headers.get(colindex));
                setCellText(cells.get(colindex), value == null ? "" : value);
            }

            // 3. Thêm vào cuối bảng
            table.addRow(newRow);
        }

        // Xoá dòng mẫu trống (dòng 1) vì chỉ dùng làm khuôn
        if(hasSampleRow){
            table.removeRow(1);
        }
    }

    private static void setCellText(XWPFTableCell cell,String value){
        XWPFParagraph paragraph = cell.getParagraphs().isEmpty()
                ? cell.addParagraph()
                : cell.getParagraphs().get(0);

        XWPFRun run;
        List<XWPFRun> runs = paragraph.getRuns();
        if(runs.isEmpty()){
            run = paragraph.createRun();
            // Word lưu font của ô trống ở pPr/rPr -> copy sang run mới
            if(paragraph.getCTP().isSetPPr() && paragraph.getCTP().getPPr().isSetRPr()){
                // getRPr() trả về CTParaRPr (khác kiểu CTRPr) -> copy phần nội dung XML bên trong
                CTParaRPr markRpr = paragraph.getCTP().getPPr().getRPr();
                CTRPr runRpr = run.getCTR().addNewRPr();
                try (XmlCursor src = markRpr.newCursor(); XmlCursor dst = runRpr.newCursor()) {
                    dst.toFirstContentToken();
                    src.copyXmlContents(dst);
                }
            }
        } else {
            run = runs.get(0);
            // bỏ các run thừa (giữ run 0 để giữ định dạng)
            for(int i = runs.size() - 1; i >= 1; i--){
                paragraph.removeRun(i);
            }
            // bỏ các text node thừa trong run 0
            while(run.getCTR().sizeOfTArray() > 1){
                run.getCTR().removeT(1);
            }
        }

//        // Hỗ trợ xuống dòng trong ô: "dòng 1\ndòng 2"
//        String[] lines = value.split("\n", -1);
//        run.setText(lines[0], 0);
//        for(int i = 1; i < lines.length; i++){
//            run.addBreak();
//            run.setText(lines[i]);
//        }
    }
}
