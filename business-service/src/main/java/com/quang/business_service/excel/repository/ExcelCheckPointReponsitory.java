package com.quang.business_service.excel.repository;

import com.quang.business_service.excel.entity.ExcelCheckPoint;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ExcelCheckPointReponsitory extends JpaRepository<ExcelCheckPoint, Long> {
    Optional<ExcelCheckPoint> findByFileHash(String fileHash);
}
