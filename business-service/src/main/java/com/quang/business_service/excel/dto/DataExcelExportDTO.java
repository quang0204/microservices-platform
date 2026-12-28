package com.quang.business_service.excel.dto;

import lombok.Data;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.fesod.sheet.annotation.format.DateTimeFormat;
import org.apache.fesod.sheet.annotation.write.style.*;
import org.apache.fesod.sheet.enums.BooleanEnum;
import org.apache.fesod.sheet.enums.poi.HorizontalAlignmentEnum;


import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@HeadRowHeight(24)
@HeadStyle(fillForegroundColor = 22, horizontalAlignment = HorizontalAlignmentEnum.CENTER)
@HeadFontStyle(bold = BooleanEnum.TRUE, fontHeightInPoints = 11)
public class DataExcelExportDTO {

    @ExcelProperty(value = "ID", index = 0)
    @ColumnWidth(14)
    @ContentStyle(dataFormat = 49)
    private String excelId;

    @ExcelProperty(value = "Họ tên", index = 1)
    @ColumnWidth(28)
    private String name;

    @ExcelProperty(value = "Email", index = 2)
    @ColumnWidth(32)
    private String email;

    @ExcelProperty(value = "Ngày giao dịch", index = 3)
    @ColumnWidth(16)
    @DateTimeFormat("dd/MM/yyyy")
    @ContentStyle(horizontalAlignment = HorizontalAlignmentEnum.CENTER)
    private LocalDate transactionDate;

    @ExcelProperty(value = "Số tiền", index = 4)
    @ColumnWidth(18)
    @ContentStyle(dataFormat = 4, horizontalAlignment = HorizontalAlignmentEnum.RIGHT)
    private BigDecimal amount;

    @ExcelProperty(value = "Trạng thái", index = 5)
    @ColumnWidth(14)
    @ContentStyle(horizontalAlignment = HorizontalAlignmentEnum.CENTER)
    private String status;
}
