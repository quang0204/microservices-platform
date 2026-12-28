package com.quang.business_service.excel.repository;

import com.quang.business_service.excel.entity.DataExcelError;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DataExcelErrorReponsitory extends JpaRepository<DataExcelError,Long> {
}
