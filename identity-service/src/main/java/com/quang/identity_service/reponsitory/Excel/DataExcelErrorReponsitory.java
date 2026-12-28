package com.quang.identity_service.reponsitory.Excel;

import com.quang.identity_service.entity.Excel.DataExcelError;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DataExcelErrorReponsitory extends JpaRepository<DataExcelError,Long> {
}
