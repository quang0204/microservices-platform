package com.quang.business_service.document.worker;

import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.document.engine.DocumentStateMachine;
import com.quang.business_service.document.engine.PdfValidator;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.PdfConverterPort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.observability.DocumentMetrics;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.business_service.document.service.DocumentAuditService;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

// Worker convert DOCX -> PDF: giới hạn luồng đồng thời bằng Semaphore, kiểm tra PDFBox, fencingToken, retry không render lại DOCX
@Component
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class PdfConversionWorker {

    static final String PDF_MIME = "application/pdf";
    static final String WORKER_ID = "pdf-worker-" + UUID.randomUUID().toString().substring(0, 8);

    GeneratedDocumentRepository documentRepository;
    ConversionJobRepository jobRepository;
    OutboxEventRepository outboxEventRepository;
    DocumentStoragePort storagePort;
    PdfConverterPort pdfConverterPort;
    PdfValidator pdfValidator;
    DocumentStateMachine stateMachine;
    DocumentAuditService auditService;
    Semaphore conversionSemaphore;

    @NonFinal
    @Autowired(required = false)
    DocumentMetrics documentMetrics;

    public PdfConversionWorker(
            GeneratedDocumentRepository documentRepository,
            ConversionJobRepository jobRepository,
            OutboxEventRepository outboxEventRepository,
            DocumentStoragePort storagePort,
            PdfConverterPort pdfConverterPort,
            PdfValidator pdfValidator,
            DocumentStateMachine stateMachine,
            DocumentAuditService auditService,
            @Value("${document.pdf.max-concurrent-conversions:3}") int maxConcurrentConversions) {
        this.documentRepository = documentRepository;
        this.jobRepository = jobRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.storagePort = storagePort;
        this.pdfConverterPort = pdfConverterPort;
        this.pdfValidator = pdfValidator;
        this.stateMachine = stateMachine;
        this.auditService = auditService;
        this.conversionSemaphore = new Semaphore(Math.max(1, maxConcurrentConversions));
    }

    @KafkaListener(topics = KafkaTopicConfig.DOC_PDF_CONVERSION_TOPIC, groupId = "doc-pdf-workers", concurrency = "3")
    public void onPdfConversionEvent(Map<String, Object> payload) {
        if (payload == null || payload.get("jobId") == null) return;
        processPdfJob(((Number) payload.get("jobId")).longValue());
    }

    public void processPdfJob(Long jobId) {
        boolean acquired = false;
        try {
            acquired = conversionSemaphore.tryAcquire(30, TimeUnit.SECONDS);
            if (!acquired) {
                deferJobDueToConcurrencyLimit(jobId);
                return;
            }
            LocalDateTime now = LocalDateTime.now();
            if (jobRepository.tryClaimJob(jobId, JobType.PDF_CONVERT, WORKER_ID, now.plusSeconds(120), now) == 0) {
                return;
            }
            ConversionJob job = jobRepository.findById(jobId).orElse(null);
            if (job != null) {
                executeConversion(job);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            if (acquired) conversionSemaphore.release();
        }
    }

    // Cho phép Admin kích hoạt retry PDF thủ công từ DOCX đã lưu mà không render lại DOCX
    @Transactional
    public void triggerManualPdfRetry(String documentId) {
        GeneratedDocument doc = documentRepository.findById(documentId)
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));
        if (doc.getDocxS3Key() == null || doc.getDocxS3Key().isBlank()) {
            throw new Appexception(ErrorCode.DOC_ARTIFACT_NOT_FOUND);
        }
        if (doc.getProcessingStatus() != ProcessingStatus.FAILED_CONVERSION
                && doc.getProcessingStatus() != ProcessingStatus.FAILED_VALIDATION) {
            throw new Appexception(ErrorCode.DOC_INVALID_TRANSITION);
        }

        ConversionJob newJob = jobRepository.save(ConversionJob.builder()
                .documentId(doc.getId())
                .jobType(JobType.PDF_CONVERT)
                .status(JobStatus.QUEUED)
                .attemptCount(0)
                .maxAttempts(5)
                .nextRetryAt(LocalDateTime.now())
                .build());

        outboxEventRepository.save(OutboxEvent.builder()
                .aggregateType("DOCUMENT")
                .aggregateId(doc.getId())
                .topic(KafkaTopicConfig.DOC_PDF_CONVERSION_TOPIC)
                .eventKey(doc.getId())
                .payload(Map.of("documentId", doc.getId(), "jobId", newJob.getId()))
                .status(OutboxStatus.PENDING)
                .nextRetryAt(LocalDateTime.now())
                .build());
    }

    private void executeConversion(ConversionJob job) {
        GeneratedDocument doc = documentRepository.findById(job.getDocumentId())
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));

        ProcessingStatus failedStage = ProcessingStatus.FAILED_CONVERSION;
        long startNs = System.nanoTime();
        MDC.put("documentId", doc.getId());
        MDC.put("jobId", String.valueOf(job.getId()));
        MDC.put("fencingToken", String.valueOf(job.getFencingToken()));
        try {
            // Bước 1: Tải file DOCX từ S3 và kiểm tra toàn vẹn SHA-256
            byte[] docxBytes = downloadAndVerifyDocx(doc);

            // Bước 2: Gọi Gotenberg (LibreOffice) chuyển DOCX -> PDF
            transitionProcessing(doc, ProcessingStatus.PDF_CONVERTING);
            byte[] pdfBytes = pdfConverterPort.convertDocxToPdf(docxBytes, doc.getDocumentNo() + ".docx");

            // Bước 3: Kiểm tra cấu trúc PDF bằng Apache PDFBox
            failedStage = ProcessingStatus.FAILED_VALIDATION;
            transitionProcessing(doc, ProcessingStatus.PDF_VALIDATING);
            int pageCount = pdfValidator.validateAndCountPages(pdfBytes);

            // Bước 4: Upload PDF lên S3 (object key riêng theo attempt + fencingToken để không ghi đè file cũ)
            String pdfKey = String.format("documents/%s/%s/%s-a%d-t%d.pdf",
                    doc.getDocTypeCode(), doc.getOwnerUserId(), doc.getDocumentNo(),
                    Math.max(1, job.getAttemptCount()), job.getFencingToken());
            StoredObjectInfo stored = storagePort.putBytes(pdfKey, pdfBytes, PDF_MIME);

            // Bước 5: Kiểm tra fencingToken -> chốt COMPLETED + chuyển businessStatus (READY_FOR_APPROVAL / APPROVED)
            completePdfJob(doc, job, stored, pageCount);
            if (documentMetrics != null) {
                documentMetrics.recordPdfConverted((System.nanoTime() - startNs) / 1_000_000L);
            }
        } catch (Exception ex) {
            if (documentMetrics != null) {
                documentMetrics.recordJobFailure(failedStage, stateMachine.classifyError(ex));
            }
            handleFailure(doc, job, failedStage, ex);
        } finally {
            MDC.remove("documentId");
            MDC.remove("jobId");
            MDC.remove("fencingToken");
        }
    }

    private byte[] downloadAndVerifyDocx(GeneratedDocument doc) {
        if (doc.getDocxS3Key() == null || doc.getDocxS3Key().isBlank()) {
            throw new Appexception(ErrorCode.DOC_ARTIFACT_NOT_FOUND);
        }
        byte[] docxBytes = storagePort.getBytes(doc.getDocxS3Key());
        if (doc.getDocxChecksumSha256() != null
                && !doc.getDocxChecksumSha256().equalsIgnoreCase(S3DocumentStorageAdapter.sha256Hex(docxBytes))) {
            throw new Appexception(ErrorCode.DOC_CHECKSUM_MISMATCH);
        }
        return docxBytes;
    }

    private void completePdfJob(GeneratedDocument doc, ConversionJob job, StoredObjectInfo stored, int pageCount) {
        LocalDateTime now = LocalDateTime.now();
        if (jobRepository.completeJobIfFencingTokenMatches(job.getId(), job.getFencingToken(), now) == 0) {
            log.warn("[PdfWorker] Bỏ qua kết quả do fencingToken không khớp (worker bị trễ lease): jobId={}, token={}",
                    job.getId(), job.getFencingToken());
            return;
        }

        doc.setConverterVersion(pdfConverterPort.engineVersion());
        doc.setPdfS3Key(stored.getObjectKey());
        doc.setPdfChecksumSha256(stored.getChecksumSha256());
        doc.setPdfFileSize(stored.getSizeBytes());
        doc.setPdfPageCount(pageCount);
        doc.setErrorCode(null);
        doc.setErrorMessage(null);

        stateMachine.assertProcessingTransition(doc.getProcessingStatus(), ProcessingStatus.COMPLETED);
        doc.setProcessingStatus(ProcessingStatus.COMPLETED);

        DocumentBusinessStatus nextBusinessStatus = doc.isRequiresApproval()
                ? DocumentBusinessStatus.READY_FOR_APPROVAL
                : DocumentBusinessStatus.APPROVED;
        stateMachine.assertBusinessTransition(doc.getBusinessStatus(), nextBusinessStatus);
        doc.setBusinessStatus(nextBusinessStatus);

        if (!doc.isRequiresApproval()) {
            doc.setApprovedById("SYSTEM");
            doc.setApprovedByUsername("SYSTEM");
            doc.setApprovalComment("AUTO_APPROVED");
            doc.setApprovedAt(now);
            java.util.Map<String, Object> autoAudit = new java.util.LinkedHashMap<>();
            autoAudit.put("documentNo", doc.getDocumentNo());
            autoAudit.put("approvalReason", "AUTO_APPROVED");
            autoAudit.put("approvalBasis", "TEMPLATE_REQUIRES_APPROVAL_FALSE");
            if (doc.getTemplateId() != null) autoAudit.put("templateId", doc.getTemplateId());
            auditService.recordSystem("DOCUMENT_AUTO_APPROVED", "DOCUMENT", doc.getId(), autoAudit);
        }

        documentRepository.save(doc);
        job.setStatus(JobStatus.SUCCEEDED);
        job.setLastError(null);
        log.info("[PdfWorker] Đã chuyển đổi và kiểm tra PDF thành công key={} ({} trang) cho documentId={}",
                stored.getObjectKey(), pageCount, doc.getId());
    }

    private void deferJobDueToConcurrencyLimit(Long jobId) {
        log.warn("[PdfWorker] Đã đạt giới hạn số luồng convert PDF đồng thời, tạm hoãn jobId={}", jobId);
        jobRepository.findById(jobId).ifPresent(j -> {
            if (j.getStatus() == JobStatus.QUEUED) {
                j.setStatus(JobStatus.RETRY_WAIT);
                j.setNextRetryAt(LocalDateTime.now().plusSeconds(15));
                jobRepository.save(j);
            }
        });
    }

    private void transitionProcessing(GeneratedDocument doc, ProcessingStatus next) {
        if (doc.getProcessingStatus() != next) {
            stateMachine.assertProcessingTransition(doc.getProcessingStatus(), next);
            doc.setProcessingStatus(next);
        }
        documentRepository.save(doc);
    }

    private void handleFailure(GeneratedDocument doc, ConversionJob job, ProcessingStatus failedStatus, Exception ex) {
        String code = ex instanceof Appexception ae ? ae.getErrorCode().name() : "PDF_CONVERSION_ERROR";
        String msg = ex.getMessage() != null && ex.getMessage().length() > 950
                ? ex.getMessage().substring(0, 950) : ex.getMessage();
        ErrorCategory category = stateMachine.classifyError(ex);
        boolean transientError = category == ErrorCategory.TRANSIENT;
        log.error("[PdfWorker] Chuyển đổi PDF thất bại documentId={}, giaiĐoạn={}, nhómLỗi={}, lỗi={}",
                doc.getId(), failedStatus, category, msg);

        doc.setErrorCode(code);
        doc.setErrorMessage(msg);
        if (stateMachine.canTransitionProcessing(doc.getProcessingStatus(), failedStatus)) {
            doc.setProcessingStatus(failedStatus);
        }
        documentRepository.save(doc);

        job.setErrorCategory(category);
        job.setFailedStage(failedStatus);
        job.setLastErrorCode(code);
        job.setLastError(msg);
        job.setLeaseOwner(null);
        job.setLeaseUntil(null);
        if (!transientError || job.getAttemptCount() >= job.getMaxAttempts()) {
            job.setStatus(JobStatus.DEAD_LETTER);
        } else {
            long backoffSec = 30L * (1L << Math.min(Math.max(0, job.getAttemptCount() - 1), 4));
            job.setStatus(JobStatus.RETRY_WAIT);
            job.setNextRetryAt(LocalDateTime.now().plusSeconds(backoffSec));
        }
        jobRepository.save(job);
    }
}
