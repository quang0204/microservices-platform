package com.quang.identity_service.service.Contract;

import com.quang.identity_service.Enums.ContractStatus;
import com.quang.identity_service.configuration.KafkaTopicConfig;
import com.quang.identity_service.entity.Contract;
import com.quang.identity_service.entity.ContractJob;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.reponsitory.ContractJobReponsitory;
import com.quang.identity_service.reponsitory.ContractReponsitory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
@Component
@RequiredArgsConstructor
@Slf4j
public class ContractJobScheduler {
    private final S3StorageService s3StorageService;
    private static final int TIME_MINUTES = 30;
    private static final int BATCH_SIZE = 5;
    private final ContractJobReponsitory  contractJobReponsitory;
    private final ContractReponsitory  contractReponsitory;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ContractJobService contractJobService;
    @Scheduled(cron ="0 */10 * * * *",zone = "Asia/Ho_Chi_Minh")
    public void contractJobScheduler( ) {
        List<ContractJob> contractJobs = contractJobService.getContractJobs(BATCH_SIZE);
        if(contractJobs == null || contractJobs.isEmpty()){
            log.info("Không có contract_job PENDING nào để đẩy vào Kafka");
            return;
        }
        for (ContractJob contractJob : contractJobs) {
            String jobId = String.valueOf(contractJob.getId());
            kafkaTemplate.send(KafkaTopicConfig.CONTRACT_GENERATION_TOPIC, jobId,jobId)
                    .whenComplete((event, ex) -> {
                if(ex != null){
                    log.error("Gửi Kafka thất bị cho contract {}", jobId, ex);
                }else {
                    log.info("Đã đẩy contract job {} cho kafka", jobId);
                }
            });
        }
    }
    @Scheduled(cron ="0 */10 * * * *",zone = "Asia/Ho_Chi_Minh")
    public void contractJobProcessingScheduler() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(TIME_MINUTES);
        List<ContractJob> contractJobs = contractJobService.getContractJobsProcessings(threshold, BATCH_SIZE);
        if(contractJobs == null || contractJobs.isEmpty()){
            return;
        }
        log.info("Đối soát {} job kẹt Processing quá {} phút ", contractJobs.size(), TIME_MINUTES);
        for (ContractJob contractJob : contractJobs) {
            checkProcessing(contractJob.getId());
        }
    }
    @Transactional
    public void checkProcessing(long id){
        ContractJob contractJob = contractJobReponsitory.findById(id)
                .orElseThrow(()->new Appexception(ErrorCode.USER_NOT_EXIT));
        if(contractJob == null|| contractJob.getStatus() != ContractStatus.PROCESSING){
            log.info("Job {} đã đổi trạng thái đối soát  trong lúc đối soát, bỏ qua",contractJob.getId());
            return;
        }
        Contract contract = contractJob.getContract();
        String pdfKey = "contracts/" + contract.getUser().getId() + "/" + contract.getContractCode() + ".pdf";
        if(s3StorageService.exits(pdfKey)){
            contract.setContractStatus(ContractStatus.COMPLETED);
            contract.setErrorMessage("Thành Công");


            contractJob.setStatus(ContractStatus.COMPLETED);
            contract.setErrorMessage("Thành Công");

        }else{
            contract.setContractStatus(ContractStatus.FAILED);
            contract.setErrorMessage("Treo PROCESSING quá \" + TIME_MINUTES + \" phút và không có PDF trên S3");


            contractJob.setStatus(ContractStatus.FAILED);
            contractJob.setErrorMessage( "Treo PROCESSING quá " + TIME_MINUTES + " phút và không có PDF trên S3");


            log.error("Job {} (contract {}): không có PDF trên S3 -> chốt FAILED",
                    contractJob.getId(), contract.getContractCode());
        }
    }
}
