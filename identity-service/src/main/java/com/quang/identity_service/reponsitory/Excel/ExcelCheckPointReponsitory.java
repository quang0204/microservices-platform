package com.quang.identity_service.reponsitory.Excel;

import com.quang.identity_service.entity.Excel.ExcelCheckPoint;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ExcelCheckPointReponsitory extends JpaRepository<ExcelCheckPoint, Long> {
    Optional<ExcelCheckPoint> findByFileHash(String fileHash);
}
