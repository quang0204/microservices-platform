package com.quang.business_service.document.worker;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.document.engine.*;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.observability.DocumentMetrics;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

// Worker sinh file DOCX: nhận job từ Kafka -> lấy/tái dùng snapshot -> chạy Rule -> render poi-tl -> lưu S3 -> đẩy job PDF
@Component
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class DocxGenerationWorker {

    static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    static final String WORKER_ID = "docx-worker-" + UUID.randomUUID().toString().substring(0, 8);

    GeneratedDocumentRepository documentRepository;
    DocumentTemplateRepository templateRepository;
    ConversionJobRepository jobRepository;
    OutboxEventRepository outboxEventRepository;
    List<DataResolver> dataResolvers;
    List<DomainInputPreparer> domainInputPreparers;
    GenericDocumentDataResolver genericDataResolver;
    ImageAssetResolver imageAssetResolver;
    RuleEngineRegistry ruleEngineRegistry;
    PoiTlDocxRenderer docxRenderer;
    DocumentStoragePort storagePort;
    DocumentStateMachine stateMachine;

    @NonFinal
    @Autowired(required = false)
    DocumentMetrics documentMetrics;

    @KafkaListener(topics = KafkaTopicConfig.DOC_GENERATION_TOPIC, groupId = "doc-docx-workers", concurrency = "3")
    public void onDocxGenerationEvent(Map<String, Object> payload) {
        if (payload == null || payload.get("jobId") == null) return;
        processDocxJob(((Number) payload.get("jobId")).longValue());
    }

    public void processDocxJob(Long jobId) {
        LocalDateTime now = LocalDateTime.now();
        // Chiếm quyền xử lý job bằng lệnh UPDATE atomic (đồng thời tăng fencingToken)
        if (jobRepository.tryClaimJob(jobId, JobType.DOCX_GEN, WORKER_ID, now.plusSeconds(120), now) == 0) {
            return;
        }
        ConversionJob job = jobRepository.findById(jobId).orElse(null);
        if (job == null) return;

        GeneratedDocument doc = documentRepository.findById(job.getDocumentId())
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));

        ProcessingStatus failedStage = ProcessingStatus.FAILED_DATA;
        long startNs = System.nanoTime();
        MDC.put("documentId", doc.getId());
        MDC.put("jobId", String.valueOf(job.getId()));
        MDC.put("fencingToken", String.valueOf(job.getFencingToken()));
        try {
            DocumentTemplate template = loadTemplate(doc);

            // Bước 1: Dùng lại snapshot đã đóng băng (nếu retry), hoặc thu thập dữ liệu + image assets mới và đóng băng nguyên tử
            ResolvedBundle bundle = resolveOrLoadSnapshot(doc, template);
            ResolvedBusinessData businessData = bundle.businessData();

            // Bước 2: Đánh giá Rule nghiệp vụ (nếu template có gắn ruleKey)
            failedStage = ProcessingStatus.FAILED_RULE;
            RuleEvaluationResult ruleResult = evaluateRule(doc, template, businessData);

            // Bước 3: Lắp ráp DocumentModel (bao gồm dynamic image assets) và render file DOCX bằng poi-tl
            failedStage = ProcessingStatus.FAILED_DOCX;
            DocumentModel model = buildDocumentModel(doc, template, businessData, ruleResult, bundle.images());
            byte[] docxBytes = docxRenderer.render(model);

            // Bước 4: Upload file DOCX lên S3 (object key riêng theo attempt + fencingToken để không ghi đè file cũ)
            String docxKey = String.format("documents/%s/%s/%s-a%d-t%d.docx",
                    doc.getDocTypeCode(), doc.getOwnerUserId(), doc.getDocumentNo(),
                    Math.max(1, job.getAttemptCount()), job.getFencingToken());
            StoredObjectInfo stored = storagePort.putBytes(docxKey, docxBytes, DOCX_MIME);

            // Bước 5: Kiểm tra fencingToken -> chốt DOCX_STORED và tạo job PDF_CONVERT + OutboxEvent
            completeDocxAndEnqueuePdf(doc, job, template, stored);
            if (documentMetrics != null) {
                documentMetrics.recordDocxRendered((System.nanoTime() - startNs) / 1_000_000L);
            }
        } catch (Exception ex) {
            handleJobFailure(doc, job, failedStage, ex);
        } finally {
            MDC.remove("documentId");
            MDC.remove("jobId");
            MDC.remove("fencingToken");
        }
    }

    private DocumentTemplate loadTemplate(GeneratedDocument doc) {
        if (doc.getTemplateId() != null) {
            return templateRepository.findById(doc.getTemplateId())
                    .orElseThrow(() -> new Appexception(ErrorCode.DOC_TEMPLATE_NOT_FOUND));
        }
        return templateRepository
                .findFirstByDocTypeCodeAndStatusOrderByVersionNoDesc(doc.getDocTypeCode(), VersionStatus.PUBLISHED)
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_TEMPLATE_NOT_FOUND));
    }

    private ResolvedBundle resolveOrLoadSnapshot(GeneratedDocument doc, DocumentTemplate template) throws Exception {
        transitionProcessing(doc, ProcessingStatus.DATA_RESOLVING);

        // Nếu đã đóng băng snapshot từ lần chạy trước, tái sử dụng toàn bộ fields + tables + assets (verify SHA-256)
        if (doc.getSnapshotPayload() != null && doc.getSnapshotSha256() != null) {
            ResolvedBusinessData restored = restoreFromSnapshot(doc);
            Map<String, DocumentModel.ImageAsset> restoredImages = imageAssetResolver.loadFromFrozenSnapshot(doc.getSnapshotPayload());
            return new ResolvedBundle(restored, restoredImages);
        }

        String docTypeCode = doc.getDocTypeCode();
        Map<String, Object> inputForResolve = doc.getRequestPayload();
        DataResolver resolver;
        if (DeclarativeRuleEvaluator.KEY.equals(template.getRuleKey())) {
            // Áp dụng Domain Preparation (nếu loại hợp đồng có đăng ký) trước khi chạy Generic Resolver
            for (DomainInputPreparer preparer : domainInputPreparers) {
                if (preparer.supports(docTypeCode)) {
                    inputForResolve = preparer.prepare(inputForResolve);
                    break;
                }
            }
            resolver = genericDataResolver;
        } else {
            resolver = dataResolvers.stream()
                    .filter(r -> r.supports(docTypeCode))
                    .findFirst()
                    .orElseThrow(() -> new Appexception(ErrorCode.DOC_TYPE_NOT_FOUND));
        }
        ResolvedBusinessData resolved = resolver.resolve(
                docTypeCode, doc.getBusinessRefId(), doc.getOwnerUserId(), inputForResolve, template.getRuleConfig());

        // Resolve và validate dynamic image assets trước khi đóng băng snapshot thống nhất (fields + tables + assets)
        ImageAssetResolver.ResolvedAssets resolvedAssets =
                imageAssetResolver.resolveForFirstAttempt(doc, template, inputForResolve != null ? inputForResolve : Map.of());

        Map<String, Object> frozen = new LinkedHashMap<>();
        frozen.put("fields", resolved.getNormalizedFields() != null ? resolved.getNormalizedFields() : Map.of());
        frozen.put("tables", resolved.getTables() != null ? resolved.getTables() : Map.of());
        if (!resolvedAssets.snapshotMetadata().isEmpty()) {
            frozen.put("assets", resolvedAssets.snapshotMetadata());
        }
        String snapshotJson = MAPPER.writeValueAsString(frozen);

        String snapshotSha = S3DocumentStorageAdapter.sha256Hex(snapshotJson.getBytes(StandardCharsets.UTF_8));
        int frozenRows = documentRepository.freezeSnapshotIfAbsent(doc.getId(), frozen, snapshotSha);
        if (frozenRows == 0) {
            // Worker khác đã đóng băng snapshot trước đó -> nạp lại snapshot chuẩn (bao gồm asset metadata) để đảm bảo bất biến
            GeneratedDocument reloaded = documentRepository.findById(doc.getId())
                    .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));
            doc.setSnapshotPayload(reloaded.getSnapshotPayload());
            doc.setSnapshotSha256(reloaded.getSnapshotSha256());
            ResolvedBusinessData restored = restoreFromSnapshot(doc);
            Map<String, DocumentModel.ImageAsset> restoredImages = imageAssetResolver.loadFromFrozenSnapshot(doc.getSnapshotPayload());
            return new ResolvedBundle(restored, restoredImages);
        }
        doc.setSnapshotPayload(frozen);
        doc.setSnapshotSha256(snapshotSha);
        return new ResolvedBundle(resolved, resolvedAssets.images());
    }

    private ResolvedBusinessData restoreFromSnapshot(GeneratedDocument doc) {
        Map<String, Object> snap = doc.getSnapshotPayload();
        Map<String, Object> fields;
        Map<String, List<Map<String, Object>>> tables;
        if (snap.containsKey("fields") && snap.get("fields") instanceof Map<?, ?>) {
            fields = MAPPER.convertValue(snap.get("fields"), new TypeReference<>() {});
            tables = snap.get("tables") != null
                    ? MAPPER.convertValue(snap.get("tables"), new TypeReference<>() {})
                    : Map.of();
        } else {
            fields = snap;
            tables = Map.of();
        }
        return ResolvedBusinessData.builder()
                .documentTypeCode(doc.getDocTypeCode())
                .businessRefId(doc.getBusinessRefId())
                .ownerUserId(doc.getOwnerUserId())
                .normalizedFields(fields)
                .tables(tables)
                .build();
    }

    private RuleEvaluationResult evaluateRule(GeneratedDocument doc, DocumentTemplate template, ResolvedBusinessData data) {
        transitionProcessing(doc, ProcessingStatus.RULE_EVALUATING);
        if (template.getRuleKey() == null || template.getRuleKey().isBlank()) {
            return RuleEvaluationResult.builder()
                    .enabledSectionCodes(List.of())
                    .derivedVariables(Map.of())
                    .build();
        }
        return ruleEngineRegistry.resolve(template.getRuleKey())
                .evaluate(data, template.getRuleConfig());
    }

    private DocumentModel buildDocumentModel(
            GeneratedDocument doc,
            DocumentTemplate template,
            ResolvedBusinessData data,
            RuleEvaluationResult ruleResult,
            Map<String, DocumentModel.ImageAsset> images) {
        transitionProcessing(doc, ProcessingStatus.DOCX_GENERATING);

        Map<String, Object> variables = new LinkedHashMap<>(data.getNormalizedFields());
        if (ruleResult.getDerivedVariables() != null) {
            variables.putAll(ruleResult.getDerivedVariables());
        }
        if (ruleResult.getEnabledSectionCodes() != null) {
            for (String sectionCode : ruleResult.getEnabledSectionCodes()) {
                variables.put("section_" + sectionCode.toLowerCase(Locale.ROOT), true);
            }
        }
        variables.put("document_no", doc.getDocumentNo());

        return DocumentModel.builder()
                .documentId(doc.getId())
                .documentNo(doc.getDocumentNo())
                .docTypeCode(doc.getDocTypeCode())
                .templateId(template.getId())
                .templateS3Key(template.getS3Key())
                .templateChecksumSha256(template.getChecksumSha256())
                .variables(Collections.unmodifiableMap(variables))
                .tables(data.getTables())
                .images(images != null ? images : Map.of())
                .build();
    }

    private record ResolvedBundle(
            ResolvedBusinessData businessData,
            Map<String, DocumentModel.ImageAsset> images) {
    }

    private void completeDocxAndEnqueuePdf(
            GeneratedDocument doc, ConversionJob job, DocumentTemplate template, StoredObjectInfo stored) {
        if (jobRepository.completeJobIfFencingTokenMatches(job.getId(), job.getFencingToken(), LocalDateTime.now()) == 0) {
            log.warn("[DocxWorker] Bỏ qua kết quả do fencingToken không khớp (worker bị trễ lease): jobId={}, token={}",
                    job.getId(), job.getFencingToken());
            return;
        }

        doc.setTemplateId(template.getId());
        doc.setRendererVersion(DocumentModel.RENDERER_ENGINE_VERSION);
        doc.setDocxS3Key(stored.getObjectKey());
        doc.setDocxChecksumSha256(stored.getChecksumSha256());
        doc.setDocxFileSize(stored.getSizeBytes());
        doc.setErrorCode(null);
        doc.setErrorMessage(null);
        transitionProcessing(doc, ProcessingStatus.DOCX_STORED);

        job.setStatus(JobStatus.SUCCEEDED);
        job.setLastError(null);

        ConversionJob pdfJob = jobRepository.save(ConversionJob.builder()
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
                .payload(Map.of("documentId", doc.getId(), "jobId", pdfJob.getId()))
                .status(OutboxStatus.PENDING)
                .nextRetryAt(LocalDateTime.now())
                .build());

        log.info("[DocxWorker] Đã lưu xong file DOCX key={} cho documentId={}", stored.getObjectKey(), doc.getId());
    }

    private void transitionProcessing(GeneratedDocument doc, ProcessingStatus next) {
        if (doc.getProcessingStatus() != next) {
            stateMachine.assertProcessingTransition(doc.getProcessingStatus(), next);
            doc.setProcessingStatus(next);
        }
        documentRepository.save(doc);
    }

    private void handleJobFailure(GeneratedDocument doc, ConversionJob job, ProcessingStatus failedStatus, Exception ex) {
        String code = ex instanceof Appexception ae ? ae.getErrorCode().name() : "DOCX_GENERATION_ERROR";
        String msg = ex.getMessage() != null && ex.getMessage().length() > 950
                ? ex.getMessage().substring(0, 950) : ex.getMessage();
        ErrorCategory category = stateMachine.classifyError(ex);
        if (documentMetrics != null) {
            documentMetrics.recordJobFailure(failedStatus, category);
        }
        boolean transientError = category == ErrorCategory.TRANSIENT;
        log.error("[DocxWorker] Xử lý thất bại documentId={}, giaiĐoạn={}, nhómLỗi={}, lỗi={}",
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
