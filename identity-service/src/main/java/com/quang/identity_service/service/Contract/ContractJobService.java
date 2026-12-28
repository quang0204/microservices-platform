package com.quang.identity_service.service.Contract;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.entity.ContractJob;
import com.quang.identity_service.reponsitory.ContractJobReponsitory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ContractJobService {
    private final ContractJobReponsitory contractJobReponsitory;

    @Transactional
    public List<ContractJob> getContractJobs(int limit) {
        List<ContractJob> contractJobs = contractJobReponsitory.findPendingJob(limit);
        for(ContractJob contractJob : contractJobs) {
            contractJob.setStatus(ContractStatus.PROCESSING);
        }
        List<ContractJob> result = contractJobReponsitory.saveAll(contractJobs);
        log.info("result={} jobs cần xử lý", result.size());
        return result;
    }
    @Transactional
    public List<ContractJob> getContractJobsProcessings(LocalDateTime dateTime, int limit) {
        List<ContractJob> contractJobs = contractJobReponsitory.findProcessingJob(dateTime, limit);
        LocalDateTime now = LocalDateTime.now();
        for(ContractJob contractJob : contractJobs) {
            contractJob.setErrorMessage("Đang đối soát lúc " + now);
        }
        List<ContractJob> result = contractJobReponsitory.saveAll(contractJobs);
        log.info("Có {} job processing cần xử lý", result.size());
        return result;
    }

}
