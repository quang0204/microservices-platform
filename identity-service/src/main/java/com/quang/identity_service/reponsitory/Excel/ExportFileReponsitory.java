package com.quang.identity_service.reponsitory.Excel;

import com.quang.identity_service.entity.Excel.ExportFile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExportFileReponsitory extends JpaRepository<ExportFile, String> {
}
