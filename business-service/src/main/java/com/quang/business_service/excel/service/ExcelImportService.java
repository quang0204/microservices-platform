package com.quang.business_service.excel.service;

import com.quang.business_service.excel.enums.ExcelStatus;
import com.quang.business_service.excel.dto.DataExcelDTO;
import com.quang.business_service.excel.entity.ExcelCheckPoint;
import com.quang.business_service.excel.repository.DataExcelReponsitory;
import com.quang.business_service.excel.repository.ExcelCheckPointReponsitory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fesod.sheet.FesodSheet;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;

import java.io.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class ExcelImportService {
    private final DataExcelReponsitory dataExcelReponsitory;
    private final BatchCommitService batchCommitService;
    private final ExcelCheckPointReponsitory excelCheckPointReponsitory;
    public ExcelCheckPoint processExcel(File excelfile) throws IOException {
        try{
            String fileHash;
            try(InputStream inputStream = new FileInputStream(excelfile)) {
                fileHash = DigestUtils.md5DigestAsHex(inputStream);
            }
            String finalFileHash = fileHash;
            ExcelCheckPoint excelCheckPoint = excelCheckPointReponsitory.findByFileHash(finalFileHash).orElseGet(()->
            { ExcelCheckPoint excelcheck = new ExcelCheckPoint();

                excelcheck.setFileName(excelfile.getName());
                excelcheck.setFileHash(finalFileHash);
                excelcheck.setLastRowNumber(1);
                excelcheck.setExcelStatus(ExcelStatus.IN_PROGRESS);
                return excelCheckPointReponsitory.save(excelcheck);


            });
            if (excelCheckPoint.getExcelStatus() == ExcelStatus.COMPLETE) {
                log.info("File [{}] đã hoàn tất import trước đó. Bỏ qua!", excelfile.getName());
                return excelCheckPoint;
            }
            log.info(">>> Khởi động import file [{}]. Tiếp tục từ sau dòng: {}", excelfile.getName(), excelCheckPoint.getLastRowNumber());
            DataExcelListener dataExcelListener = new DataExcelListener
                    (excelCheckPoint.getId(),excelCheckPoint.getLastRowNumber(),batchCommitService);

            FesodSheet.read(excelfile, DataExcelDTO.class,dataExcelListener)
                    .autoTrim(Boolean.TRUE)
                    .ignoreEmptyRow(Boolean.TRUE)
                    .sheet(0)
                    .headRowNumber(excelCheckPoint.getLastRowNumber())
                    .doRead();
            return excelCheckPointReponsitory.findById(excelCheckPoint.getId()).orElse(excelCheckPoint);
        }catch (Exception e) {
            log.error("Lỗi khi import file Excel: ", e);
            throw new RuntimeException("Import thất bại: " + e.getMessage(), e);
        }
    }
}
