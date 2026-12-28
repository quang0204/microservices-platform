package com.quang.business_service.excel.repository;

import com.quang.business_service.excel.entity.ExportFile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExportFileReponsitory extends JpaRepository<ExportFile, String> {
}
