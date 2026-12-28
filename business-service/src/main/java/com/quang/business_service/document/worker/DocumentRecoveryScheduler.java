package com.quang.business_service.document.worker;

import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.document.engine.DocumentStateMachine;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.ErrorCategory;
import com.quang.business_service.document.enums.JobStatus;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.OutboxStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.business_service.document.service.DocumentAuditService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

// Thu hồi job bị treo quá hạn lease (do worker crash) và đẩy lại các job RETRY_WAIT đã đến hạn
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class DocumentRecoveryScheduler {

    static final int BATCH_SIZE = 20;
    static final String LEASE_EXPIRED_ERROR_CODE = "WORKER_LEASE_EXPIRED_MAX_ATTEMPTS";
    static final String LEASE_EXPIRED_ERROR_MSG = "Worker lease expired and max attempts reached";

    ConversionJobRepository jobRepository;
    GeneratedDocumentRepository documentRepository;
    OutboxEventRepository outboxEventRepository;
    DocumentStateMachine stateMachine;
    DocumentAuditService auditService;

    @Scheduled(fixedDelayString = "${document.recovery.lease-poll-ms:30000}")
    @Transactional
    public void recoverStuckAndDueRetryJobs() {
        LocalDateTime now = LocalDateTime.now();
        recoverExpiredLeaseJobs(now);
        recoverDueRetryJobs(now);
    }

    private void recoverExpiredLeaseJobs(LocalDateTime now) {
        for (ConversionJob job : jobRepository.findExpiredLeasedJobsForUpdate(now, BATCH_SIZE)) {
            if (job.getAttemptCount() >= job.getMaxAttempts()) {
                moveJobToDeadLetter(job);
            } else {
                requeueJob(job, now);
                log.warn("[KhôiPhụcJob] Đã thu hồi job quá hạn lease và đưa lại hàng đợi: jobId={} (documentId={})",
                        job.getId(), job.getDocumentId());
            }
        }
    }

    private void recoverDueRetryJobs(LocalDateTime now) {
        for (ConversionJob job : jobRepository.findDueRetryJobsForUpdate(now, BATCH_SIZE)) {
            requeueJob(job, now);
            log.info("[KhôiPhụcJob] Đã đẩy lại job chờ thử lại (RETRY_WAIT): jobId={} (lầnThử={})",
                    job.getId(), job.getAttemptCount());
        }
    }

    // Đưa job về QUEUED rồi mới ghi OutboxEvent trong cùng transaction; không tăng attemptCount hay fencingToken
    private void requeueJob(ConversionJob job, LocalDateTime now) {
        job.setStatus(JobStatus.QUEUED);
        job.setLeaseOwner(null);
        job.setLeaseUntil(null);
        job.setNextRetryAt(now);
        jobRepository.save(job);
        enqueueOutbox(job, now);
    }

    // Chuyển job quá hạn lease đã hết lượt thử sang DEAD_LETTER, giải phóng lease, cập nhật document và ghi audit SYSTEM
    private void moveJobToDeadLetter(ConversionJob job) {
        ProcessingStatus defaultFailedStage = job.getJobType() == JobType.DOCX_GEN
                ? ProcessingStatus.FAILED_DOCX
                : ProcessingStatus.FAILED_CONVERSION;

        job.setStatus(JobStatus.DEAD_LETTER);
        job.setLeaseOwner(null);
        job.setLeaseUntil(null);
        job.setErrorCategory(ErrorCategory.TRANSIENT);
        job.setFailedStage(defaultFailedStage);
        job.setLastErrorCode(LEASE_EXPIRED_ERROR_CODE);
        job.setLastError(LEASE_EXPIRED_ERROR_MSG);
        jobRepository.save(job);

        documentRepository.findById(job.getDocumentId()).ifPresent(doc -> {
            ProcessingStatus targetFailedStage = resolveFailedStage(doc.getProcessingStatus(), defaultFailedStage);
            if (stateMachine.canTransitionProcessing(doc.getProcessingStatus(), targetFailedStage)) {
                doc.setProcessingStatus(targetFailedStage);
            }
            doc.setErrorCode(LEASE_EXPIRED_ERROR_CODE);
            doc.setErrorMessage(LEASE_EXPIRED_ERROR_MSG);
            documentRepository.save(doc);
        });

        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("jobId", job.getId());
        auditDetail.put("jobType", job.getJobType().name());
        auditDetail.put("attemptCount", job.getAttemptCount());
        auditDetail.put("maxAttempts", job.getMaxAttempts());
        auditDetail.put("reason", LEASE_EXPIRED_ERROR_CODE);
        auditService.recordSystem("JOB_MOVED_TO_DEAD_LETTER", "DOCUMENT", job.getDocumentId(), auditDetail);

        log.error("[KhôiPhụcJob] Job quá hạn lease và đã đạt số lần thử tối đa -> DEAD_LETTER: jobId={} (documentId={}, attempts={}/{})",
                job.getId(), job.getDocumentId(), job.getAttemptCount(), job.getMaxAttempts());
    }

    private ProcessingStatus resolveFailedStage(ProcessingStatus current, ProcessingStatus fallback) {
        if (current == null) return fallback;
        return switch (current) {
            case DATA_RESOLVING -> ProcessingStatus.FAILED_DATA;
            case RULE_EVALUATING -> ProcessingStatus.FAILED_RULE;
            case DOCX_GENERATING -> ProcessingStatus.FAILED_DOCX;
            case PDF_CONVERTING -> ProcessingStatus.FAILED_CONVERSION;
            case PDF_VALIDATING -> ProcessingStatus.FAILED_VALIDATION;
            default -> fallback;
        };
    }

    private void enqueueOutbox(ConversionJob job, LocalDateTime now) {
        String topic = job.getJobType() == JobType.DOCX_GEN
                ? KafkaTopicConfig.DOC_GENERATION_TOPIC
                : KafkaTopicConfig.DOC_PDF_CONVERSION_TOPIC;
        outboxEventRepository.save(OutboxEvent.builder()
                .aggregateType("DOCUMENT")
                .aggregateId(job.getDocumentId())
                .topic(topic)
                .eventKey(job.getDocumentId())
                .payload(Map.of("documentId", job.getDocumentId(), "jobId", job.getId()))
                .status(OutboxStatus.PENDING)
                .nextRetryAt(now)
                .build());
    }
}
