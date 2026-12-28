package com.quang.business_service.excel.service;

import com.quang.business_service.excel.enums.ExcelStatus;
import com.quang.business_service.excel.entity.DataExcel;
import com.quang.business_service.excel.entity.DataExcelError;
import com.quang.business_service.excel.entity.ExcelCheckPoint;
import com.quang.business_service.excel.repository.DataExcelErrorReponsitory;
import com.quang.business_service.excel.repository.DataExcelReponsitory;
import com.quang.business_service.excel.repository.ExcelCheckPointReponsitory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
@Service
@Slf4j
@RequiredArgsConstructor
public class BatchCommitService {
    private final DataExcelReponsitory dataExcelReponsitory;
    private final ExcelCheckPointReponsitory excelCheckPointReponsitory;
    private final DataExcelErrorReponsitory  dataExcelErrorReponsitory;
    @Transactional
    public void saveBatchAnhCheckPoint(Long id,List<DataExcel> records, int currentProcessRow){
        if(!records.isEmpty()){
            dataExcelReponsitory.saveAll(records);
        }
        ExcelCheckPoint excelCheckPoint = excelCheckPointReponsitory
                .findById(id).orElseThrow(()->new IllegalStateException("Khong tim thay Job excel id: "+id));
        excelCheckPoint.setLastRowNumber(currentProcessRow);
        log.info(">>> Đã commit thành công batch {} bản ghi. Checkpoint cập nhật tại dòng: {}", records.size(), currentProcessRow);
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recorderror (Long id,int rowIndex,String errorReason,String rowData){
        DataExcelError dataExcelError = DataExcelError.builder()
                .jobId(id)
                .rowIndex(rowIndex)
                .errorReason(errorReason)
                .rawData(rowData)
                .build();
        dataExcelErrorReponsitory.save(dataExcelError);
        log.warn("Dòng [{}] bị lỗi: {} | Data: {}", rowIndex, errorReason, rowData);
    }
    @Transactional
    public void ExcelComplete(Long id,int totalProcessRows){
        ExcelCheckPoint excelCheckPoint = excelCheckPointReponsitory
                .findById(id).orElseThrow(()->new IllegalStateException("Khong tim thay Job excel id: "+id));
        excelCheckPoint.setExcelStatus(ExcelStatus.COMPLETE);
        excelCheckPoint.setLastRowNumber(totalProcessRows);
        excelCheckPoint.setTotalRows(totalProcessRows);
        excelCheckPointReponsitory.save(excelCheckPoint);
        log.info(">>> HOÀN TẤT TOÀN BỘ FILE! Tổng số dòng: {}", totalProcessRows);
    }
}
