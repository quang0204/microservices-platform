package com.quang.business_service.excel.service;

import com.quang.business_service.excel.service.FreezeHeaderHandler;
import com.quang.business_service.excel.dto.DataExcelExportDTO;
import com.quang.business_service.excel.dto.ExportFilter;
import com.quang.business_service.excel.entity.DataExcel;
import com.quang.business_service.excel.entity.ExportFile;
import com.quang.business_service.excel.mapper.DataExcellMapper;
import com.quang.business_service.excel.repository.DataExcelExportReponsitory;
import com.quang.business_service.excel.repository.ExportFileReponsitory;
import com.quang.business_service.excel.service.S3StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.write.builder.ExcelWriterBuilder;
import org.apache.fesod.sheet.write.metadata.WriteSheet;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;


@Service
@RequiredArgsConstructor
@Slf4j
public class ExcelExportService {
   private final DataExcelExportReponsitory dataExcelExportReponsitory;
   private final ExportFileReponsitory  exportFileReponsitory;
   private final S3StorageService s3StorageService;
   private final DataExcellMapper  dataExcellMapper;
   private static final int PAGE_SIZE = 1000;
   private static final Set<String> allow_colums = Set.of( "excelId", "name", "email", "transactionDate", "amount", "status");
   public String exportExcel(ExportFilter exportFilter) throws IOException {
       if (exportFilter.getDate() != null && (exportFilter.getFromDate() != null || exportFilter.getToDate() != null)) {
           throw new IllegalArgumentException("Chỉ chọn 1 ngày cụ thể HOẶC khoảng từ ngày - đến ngày");
       }
       LocalDate from = exportFilter.getDate() != null ? exportFilter.getDate() : exportFilter.getFromDate();
       LocalDate to   = exportFilter.getDate() != null ? exportFilter.getDate() : exportFilter.getToDate();
       if (from != null && to != null && from.isAfter(to))
           throw new IllegalArgumentException("Từ ngày phải <= đến ngày");
       if (exportFilter.getMinAmount() != null && exportFilter.getMaxAmount() != null
               && exportFilter.getMinAmount().compareTo(exportFilter.getMaxAmount()) > 0)
           throw new IllegalArgumentException("minAmount phải <= maxAmount");
       validateColumns(exportFilter.getColumns());

       long total = dataExcelExportReponsitory.countByFilter(exportFilter.getExcelId(), exportFilter.getStatus(), exportFilter.getName(), exportFilter.getEmail(),
               from, to, exportFilter.getMinAmount(), exportFilter.getMaxAmount());
       if (total == 0) throw new IllegalArgumentException("Không có dữ liệu phù hợp bộ lọc");
       ByteArrayOutputStream out = new ByteArrayOutputStream();

       long lastId = 0;
       try{
           ExcelWriterBuilder builder = FesodSheet.write(out, DataExcelExportDTO.class)
                   .registerWriteHandler(new FreezeHeaderHandler());
           if (exportFilter.getColumns() != null && !exportFilter.getColumns().isEmpty()) {
               builder.includeColumnFieldNames(exportFilter.getColumns());
           }
           try (ExcelWriter writer = builder.build()){
           WriteSheet writeSheet = FesodSheet.writerSheet("Data").build();
           while (true) {
               List<DataExcel> page = dataExcelExportReponsitory.findPage(lastId, exportFilter.getExcelId(), exportFilter.getStatus(), exportFilter.getName(), exportFilter.getEmail(),
                       from, to, exportFilter.getMinAmount(), exportFilter.getMaxAmount(), PageRequest.of(0, PAGE_SIZE));
               if (page == null || page.isEmpty()) {
                   break;
               }
               writer.write(page.stream().map(dataExcellMapper::toDataExcelExportDTO).toList(), writeSheet);
               lastId = page.get(page.size()-1).getId();
           }

       }
           byte[] bytes = out.toByteArray();
           String key = "exports/" + LocalDate.now() + "/" + UUID.randomUUID() + ".xlsx";

           s3StorageService.uploadBytes(key, bytes, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
           log.info("Upload thành cong file {} lên s3",key);
           ExportFile saved = exportFileReponsitory.save(ExportFile.builder()
                   .s3Key(key)
                   .fileName("export-" + LocalDate.now() + ".xlsx")
                   .createdAt(LocalDateTime.now())
                   .build());

          log.info("Id file excel: {}",saved.getId());
           return saved.getId();
       }catch (Exception e){

           throw new RuntimeException("Export thất bại: " + e.getMessage(), e);
       }

   }
    private void validateColumns(List<String> columns) {
        if (columns == null) return;
        for (String c : columns) {
            if (!allow_colums.contains(c))
                throw new IllegalArgumentException("Cột không hợp lệ: " + c);
        }
    }
    public String getDownloadUrl(String id) {
        ExportFile file = exportFileReponsitory.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy file export"));

        String url = s3StorageService.presignedGetUrl(file.getS3Key(), Duration.ofMinutes(15)).toString();
        log.info("Download url: {}",url);
        return url;
    }

}
