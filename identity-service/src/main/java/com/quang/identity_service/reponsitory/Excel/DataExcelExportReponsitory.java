package com.quang.identity_service.reponsitory.Excel;

import com.quang.identity_service.entity.Excel.DataExcel;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface DataExcelExportReponsitory extends JpaRepository<DataExcel, Long> {
    @Query("""
        SELECT d FROM DataExcel d
        WHERE d.id > :lastId
          AND (CAST(:excelId AS long) IS NULL OR d.excelId = :excelId)
          AND (:status IS NULL OR d.status = :status)
          AND (:name  IS NULL OR LOWER(d.name)  LIKE LOWER(CONCAT('%', CAST(:name AS string), '%')))
          AND (:email IS NULL OR LOWER(d.email) LIKE LOWER(CONCAT('%', CAST(:email AS string), '%')))
          AND (CAST(:fromDate AS date) IS NULL OR d.transactionDate >= :fromDate)
          AND (CAST(:toDate AS date)   IS NULL OR d.transactionDate <= :toDate)
          AND (CAST(:minAmount AS bigdecimal) IS NULL OR d.amount >= :minAmount)
          AND (CAST(:maxAmount AS bigdecimal) IS NULL OR d.amount <= :maxAmount)
        ORDER BY d.id
        """)
    List<DataExcel> findPage(@Param("lastId") Long lastId,
                             @Param("excelId") Long excelId,
                             @Param("status") String status,
                             @Param("name") String name,
                             @Param("email") String email,
                             @Param("fromDate") LocalDate fromDate,
                             @Param("toDate") LocalDate toDate,
                             @Param("minAmount") BigDecimal minAmount,
                             @Param("maxAmount") BigDecimal maxAmount,
                             Pageable pageable);

    @Query("""
        SELECT COUNT(d) FROM DataExcel d
        WHERE (CAST(:excelId AS long) IS NULL OR d.excelId = :excelId)
          AND (:status IS NULL OR d.status = :status)
          AND (:name  IS NULL OR LOWER(d.name)  LIKE LOWER(CONCAT('%', CAST(:name AS string), '%')))
          AND (:email IS NULL OR LOWER(d.email) LIKE LOWER(CONCAT('%', CAST(:email AS string), '%')))
          AND (CAST(:fromDate AS date) IS NULL OR d.transactionDate >= :fromDate)
          AND (CAST(:toDate AS date)   IS NULL OR d.transactionDate <= :toDate)
          AND (CAST(:minAmount AS bigdecimal) IS NULL OR d.amount >= :minAmount)
          AND (CAST(:maxAmount AS bigdecimal) IS NULL OR d.amount <= :maxAmount)
        """)
    long countByFilter(@Param("excelId") Long excelId,
                       @Param("status") String status,
                       @Param("name") String name,
                       @Param("email") String email,
                       @Param("fromDate") LocalDate fromDate,
                       @Param("toDate") LocalDate toDate,
                       @Param("minAmount") BigDecimal minAmount,
                       @Param("maxAmount") BigDecimal maxAmount);
}
