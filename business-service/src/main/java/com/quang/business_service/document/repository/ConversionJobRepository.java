package com.quang.business_service.document.repository;

import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.enums.JobStatus;
import com.quang.business_service.document.enums.JobType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ConversionJobRepository extends JpaRepository<ConversionJob, Long> {

    Optional<ConversionJob> findTopByDocumentIdAndJobTypeOrderByIdDesc(String documentId, JobType jobType);

    // Atomic lease claim: chỉ đúng 1 worker giành được quyền xử lý job tại 1 thời điểm
    @Modifying
    @Transactional
    @Query("""
            UPDATE ConversionJob j
            SET j.status = 'RUNNING',
                j.leaseOwner = :owner,
                j.leaseUntil = :leaseUntil,
                j.attemptCount = j.attemptCount + 1,
                j.fencingToken = j.fencingToken + 1,
                j.updatedAt = :now
            WHERE j.id = :jobId
              AND j.jobType = :jobType
              AND (j.status IN ('QUEUED', 'RETRY_WAIT')
                   OR (j.status IN ('LEASED', 'RUNNING') AND (j.leaseUntil IS NULL OR j.leaseUntil < :now)))
            """)
    int tryClaimJob(
            @Param("jobId") Long jobId,
            @Param("jobType") JobType jobType,
            @Param("owner") String owner,
            @Param("leaseUntil") LocalDateTime leaseUntil,
            @Param("now") LocalDateTime now);

    // Chốt hoàn tất job có kiểm tra fencingToken: chặn worker cũ bị trễ lease ghi đè kết quả của worker mới
    @Modifying
    @Transactional
    @Query("""
            UPDATE ConversionJob j
            SET j.status = 'SUCCEEDED',
                j.lastError = null,
                j.leaseOwner = null,
                j.leaseUntil = null,
                j.updatedAt = :now
            WHERE j.id = :jobId
              AND j.fencingToken = :fencingToken
              AND j.status = 'RUNNING'
            """)
    int completeJobIfFencingTokenMatches(
            @Param("jobId") Long jobId,
            @Param("fencingToken") long fencingToken,
            @Param("now") LocalDateTime now);

    @Query(value = """
            SELECT * FROM conversion_job
            WHERE status IN ('LEASED', 'RUNNING')
              AND lease_until IS NOT NULL
              AND lease_until < :now
            ORDER BY id ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<ConversionJob> findExpiredLeasedJobsForUpdate(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Query(value = """
            SELECT * FROM conversion_job
            WHERE status = 'RETRY_WAIT'
              AND next_retry_at <= :now
            ORDER BY id ASC
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<ConversionJob> findDueRetryJobsForUpdate(@Param("now") LocalDateTime now, @Param("limit") int limit);

    List<ConversionJob> findByDocumentIdAndJobTypeAndStatusIn(String documentId, JobType jobType, List<JobStatus> statuses);

    long countByStatus(JobStatus status);
}
