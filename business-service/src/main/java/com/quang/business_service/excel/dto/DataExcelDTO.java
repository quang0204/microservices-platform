package com.quang.business_service.excel.dto;

import lombok.*;
import lombok.experimental.FieldDefaults;
import org.apache.fesod.sheet.annotation.ExcelProperty;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class DataExcelDTO {
    @ExcelProperty(index = 0)
      String excelId;
    @ExcelProperty(index = 1)
     String name;
    @ExcelProperty(index = 2)
    String email;
    @ExcelProperty(index = 3)
    String transactionDate;
    @ExcelProperty(index = 4)
     String amount;
    @ExcelProperty(index = 5)
    String status;
}
