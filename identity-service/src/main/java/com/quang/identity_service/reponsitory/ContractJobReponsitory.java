package com.quang.identity_service.reponsitory;

import com.quang.identity_service.entity.ContractJob;
import io.lettuce.core.dynamic.annotation.Param;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;

public interface ContractJobReponsitory extends JpaRepository<ContractJob, Long> {
    @Query(value = """
select * from contract_job
where status = 'PENDING'
order by created_date ASC
limit :limit
for update skip locked
""",nativeQuery = true)
    List<ContractJob> findPendingJob(@Param("limit") int limit);

    @Query(value = """
SELECT * FROM contract_job
WHERE status = 'PROCESSING' AND updated_date < :timestamp
ORDER BY updated_date ASC
LIMIT :limit
FOR UPDATE SKIP LOCKED
""", nativeQuery = true)
    List<ContractJob> findProcessingJob(@Param("timestamp") LocalDateTime timestamp,
                                             @Param("limit") int limit);
}
