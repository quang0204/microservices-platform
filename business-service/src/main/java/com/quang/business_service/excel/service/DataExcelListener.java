package com.quang.business_service.excel.service;

import com.quang.business_service.excel.dto.DataExcelDTO;
import com.quang.business_service.excel.entity.DataExcel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.exception.ExcelDataConvertException;
import org.apache.fesod.sheet.metadata.data.ReadCellData;
import org.apache.fesod.sheet.read.listener.ReadListener;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@RequiredArgsConstructor
@Slf4j
public class DataExcelListener implements ReadListener<DataExcelDTO> {

    private static final int BATCH_SIZE = 500;
    private final Long jobId;
    private final int lastCheckpointRow;
    private final BatchCommitService batchCommitService;
    private final List<DataExcel> dataExcelList = new ArrayList<>(BATCH_SIZE);

    private int currentRowIndex =0;
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[A-Za-z0-9+_.-]+@(.+)$");
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    @Override
    public void invokeHead(Map<Integer, ReadCellData<?>> headMap, AnalysisContext context) {
        log.info("Phát hiện Header tại dòng: {}", context.readRowHolder().getRowIndex());
    }

    @Override
    public void onException(Exception exception, AnalysisContext context) {
        if (exception instanceof ExcelDataConvertException convertException) {
            int errorRowIndex = convertException.getRowIndex() + 1;
            int errorColumnIndex = convertException.getColumnIndex();
            currentRowIndex = errorRowIndex;

            String cellValue = "null";
            if (convertException.getCellData() != null) {
                cellValue = convertException.getCellData().getStringValue();
                if (cellValue == null && convertException.getCellData().getNumberValue() != null) {
                    cellValue = convertException.getCellData().getNumberValue().toString();
                }
            }

            String reason = String.format("Cột thứ %d sai định dạng dữ liệu (Giá trị: '%s')", errorColumnIndex, cellValue);
            batchCommitService.recorderror(jobId, errorRowIndex, reason, cellValue);
            return;
        }

        log.error("Lỗi crash hệ thống tại dòng {}: ", context.readRowHolder().getRowIndex(), exception);
        throw new RuntimeException(exception);
    }

    @Override
    public void invoke(DataExcelDTO data, AnalysisContext context) {
        currentRowIndex = context.readRowHolder().getRowIndex() + 1;


        if (currentRowIndex <= lastCheckpointRow) {
            return;
        }

        String rawData = String.format("ID=%s, Name=%s, Email=%s, Date=%s, Amount=%s, Status=%s",
                data.getExcelId(), data.getName(), data.getEmail(),
                data.getTransactionDate(), data.getAmount(), data.getStatus());


        String validationError = validateData(data);
        if (validationError != null) {
            batchCommitService.recorderror(jobId, currentRowIndex, validationError, rawData);
            return;
        }


        try {
            Long id = (data.getExcelId() != null && !data.getExcelId().isBlank())
                    ? Long.parseLong(data.getExcelId().trim()) : null;

            LocalDate date = (data.getTransactionDate() != null && !data.getTransactionDate().isBlank())
                    ? LocalDate.parse(data.getTransactionDate().trim(), DATE_FORMATTER) : null;

            BigDecimal amount = (data.getAmount() != null && !data.getAmount().isBlank())
                    ? new BigDecimal(data.getAmount().trim()) : null;

            DataExcel record = DataExcel.builder()
                    .excelId(id)
                    .name(data.getName() != null ? data.getName().trim() : null)
                    .email(data.getEmail() != null ? data.getEmail().trim() : null)
                    .transactionDate(date)
                    .amount(amount)
                    .status(data.getStatus() != null ? data.getStatus().trim() : null)
                    .build();

            dataExcelList.add(record);

            if (dataExcelList.size() >= BATCH_SIZE) {
                batchCommitService.saveBatchAnhCheckPoint(jobId, dataExcelList, currentRowIndex);
                dataExcelList.clear();
            }

        } catch (Exception ex) {

            log.warn("Dòng {} parse dữ liệu thất bại: {}", currentRowIndex, ex.getMessage());
            batchCommitService.recorderror(jobId, currentRowIndex, "Lỗi ép kiểu dữ liệu: " + ex.getMessage(), rawData);
        }
    }

    @Override
    public void doAfterAllAnalysed(AnalysisContext context) {
        if (!dataExcelList.isEmpty()) {
            batchCommitService.saveBatchAnhCheckPoint(jobId, dataExcelList, currentRowIndex);
            dataExcelList.clear();
        }
        batchCommitService.ExcelComplete(jobId, currentRowIndex);
    }

    private String validateData(DataExcelDTO data) {
        if (data.getExcelId() == null || data.getExcelId().isBlank()) {
            return "ID không được để trống";
        }
        if (data.getName() == null || data.getName().isBlank()) {
            return "Name không được để trống";
        }
        if (data.getEmail() == null || !EMAIL_PATTERN.matcher(data.getEmail().trim()).matches()) {
            return "Email không hợp lệ: " + data.getEmail();
        }
        if (data.getTransactionDate() == null || data.getTransactionDate().isBlank()) {
            return "Date không được để trống";
        }
        if (data.getAmount() == null || data.getAmount().isBlank()) {
            return "Amount không được để trống";
        }
        if (data.getStatus() == null || data.getStatus().isBlank()) {
            return "Status không được để trống";
        }
        return null;
    }
}