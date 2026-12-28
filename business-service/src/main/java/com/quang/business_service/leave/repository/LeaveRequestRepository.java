package com.quang.business_service.leave.repository;

import com.quang.business_service.leave.enums.LeaveStatus;
import com.quang.business_service.leave.entity.LeaveRequest;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

// Câu lênh (:param is null or field = :param)
@Repository
public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, String> {
    @Query("""
            SELECT lr FROM LeaveRequest lr
            WHERE (:status IS NULL OR lr.status = :status)
              AND (:reason IS NULL OR LOWER(lr.reason) LIKE LOWER(CONCAT('%', CAST(:reason AS string), '%')))
              AND (CAST(:startFromDate AS date) IS NULL OR lr.startTime >= :startFromDate)
              AND (CAST(:startToDate AS date) IS NULL OR lr.startTime <= :startToDate)
              AND (CAST(:endFromDate AS date) IS NULL OR lr.endTime >= :endFromDate)
              AND (CAST(:endToDate AS date) IS NULL OR lr.endTime <= :endToDate)
              AND (CAST(:createdFromDate AS date) IS NULL OR lr.createdAt >= :createdFromDate)
              AND (CAST(:createdToDate AS date) IS NULL OR lr.createdAt <= :createdToDate)
            ORDER BY CASE lr.status
                WHEN 'PENDING' THEN 1
                WHEN 'APPROVED' THEN 2
                WHEN 'REJECTED' THEN 3
                WHEN 'CANCELED' THEN 4
                ELSE 5
            END ASC, lr.createdAt DESC, lr.id DESC
            """)
    Page<LeaveRequest> findByFilter(@Param("status") String status,
                                     @Param("reason") String reason,
                                     @Param("startFromDate") LocalDate startFromDate,
                                     @Param("startToDate") LocalDate startToDate,
                                     @Param("endFromDate") LocalDate endFromDate,
                                     @Param("endToDate") LocalDate endToDate,
                                     @Param("createdFromDate") LocalDateTime createdFromDate,
                                     @Param("createdToDate") LocalDateTime createdToDate,
                                     Pageable pageable);
    @Query("""
            SELECT lr FROM LeaveRequest lr
            WHERE lr.makerUsername = :makerName
            ORDER BY CASE lr.status
                WHEN 'PENDING' THEN 1
                WHEN 'APPROVED' THEN 2
                WHEN 'REJECTED' THEN 3
                WHEN 'CANCELED' THEN 4
                ELSE 5
            END ASC, lr.createdAt DESC, lr.id DESC
            """)
    Page<LeaveRequest> findMyRequests(@Param("makerName") String makerName, Pageable pageable);
     @Query("SELECT COUNT(lr) > 0 FROM LeaveRequest lr " +
             "WHERE lr.leaveType = 'WEEKEND' AND FUNCTION('YEAR', lr.startTime) = :year")
     boolean existsWeekendByYear(@Param("year") int year);

     @Query("""
    SELECT lr FROM LeaveRequest lr
    WHERE lr.startTime BETWEEN :startOfYear AND :endOfYear
    ORDER BY lr.startTime ASC
""")
     List<LeaveRequest> findAllByYearOrderByStartTime(
             @Param("startOfYear") LocalDate startOfYear,
             @Param("endOfYear") LocalDate endOfYear
     );
    @Query("""
            SELECT lr FROM LeaveRequest lr
            WHERE (:status IS NULL OR lr.status = :status)
            """)
    List<LeaveRequest> findAllByPending(@Param("status") LeaveStatus status);
    @Query(value = """
    SELECT *
    FROM leave_request
    WHERE status = :status
    ORDER BY id
    LIMIT 5
    FOR UPDATE SKIP LOCKED
    """, nativeQuery = true)
    List<LeaveRequest> findAllByStatus(@Param("status") LeaveStatus status);
    @Query("""
        SELECT lr FROM LeaveRequest lr
        WHERE lr.makerId = :makerId
        ORDER BY CASE lr.status
            WHEN 'PENDING' THEN 1
            WHEN 'APPROVED' THEN 2
            WHEN 'REJECTED' THEN 3
            WHEN 'CANCELED' THEN 4
            ELSE 5
        END ASC, lr.createdAt DESC, lr.id DESC
        """)
    Page<LeaveRequest> findMyRequestsByMakerId(@Param("makerId") String makerId, Pageable pageable);

}
