package com.quang.business_service.document.worker;

import com.quang.business_service.document.engine.*;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocxGenerationWorkerTest {

    @Mock GeneratedDocumentRepository documentRepository;
    @Mock DocumentTemplateRepository templateRepository;
    @Mock ConversionJobRepository jobRepository;
    @Mock OutboxEventRepository outboxEventRepository;
    @Mock DataResolver dataResolver;
    @Mock DocumentRuleEvaluator ruleEvaluator;
    @Mock PoiTlDocxRenderer docxRenderer;
    @Mock DocumentStoragePort storagePort;

    private DocxGenerationWorker worker;

    @BeforeEach
    void setUp() {
        lenient().when(ruleEvaluator.implementationKey()).thenReturn("LOAN_CONTRACT_V1");
        RuleEngineRegistry registry = new RuleEngineRegistry(List.of(ruleEvaluator));
        worker = new DocxGenerationWorker(
                documentRepository, templateRepository, jobRepository, outboxEventRepository,
                List.of(dataResolver), List.of(), new GenericDocumentDataResolver(),
                new ImageAssetResolver(storagePort), registry, docxRenderer, storagePort, new DocumentStateMachine());
    }

    @Test
    void twoWorkersClaimingSameJobOrDuplicateKafkaEventOnlyProcessesOnce() {
        when(jobRepository.tryClaimJob(eq(10L), eq(JobType.DOCX_GEN), anyString(), any(), any())).thenReturn(0);
        worker.onDocxGenerationEvent(Map.of("jobId", 10L));
        verifyNoInteractions(documentRepository, docxRenderer, storagePort, outboxEventRepository);
    }

    @Test
    void retryReusesFrozenSnapshotWithoutCallingDataResolverAndEnqueuesPdfOutbox() {
        DocumentTemplate tpl = DocumentTemplate.builder()
                .id(10L).docTypeCode("LOAN_CONTRACT").versionNo(1)
                .ruleKey("LOAN_CONTRACT_V1").s3Key("tpl/base.docx").checksumSha256("sha-base").build();
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-1").documentNo("LOAN-2026-001").templateId(10L).docTypeCode("LOAN_CONTRACT")
                .businessRefId("LOAN-1").ownerUserId("sub-cust")
                .requestPayload(Map.of("loanAmount", 1500000000))
                .snapshotPayload(Map.of("fields", Map.of("customer_name", "Frozen Customer"), "tables", Map.of()))
                .snapshotSha256("frozen-sha-123")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.FAILED_DOCX).build();
        ConversionJob job = ConversionJob.builder()
                .id(10L).documentId("doc-1").jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING).attemptCount(2).fencingToken(2L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(10L), eq(JobType.DOCX_GEN), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(10L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-1")).thenReturn(Optional.of(doc));
        when(templateRepository.findById(10L)).thenReturn(Optional.of(tpl));
        when(ruleEvaluator.evaluate(any(ResolvedBusinessData.class), any()))
                .thenReturn(RuleEvaluationResult.builder()
                        .enabledSectionCodes(List.of("CUSTOMER_INFORMATION")).derivedVariables(Map.of()).build());
        when(docxRenderer.render(any(DocumentModel.class))).thenReturn("docx-bytes".getBytes());
        when(storagePort.putBytes(anyString(), any(), anyString()))
                .thenReturn(StoredObjectInfo.builder().bucket("bank-docs").objectKey("documents/doc-1-a2-t2.docx")
                        .checksumSha256("sha-docx").sizeBytes(10L).contentType("docx").build());
        when(jobRepository.completeJobIfFencingTokenMatches(eq(10L), eq(2L), any())).thenReturn(1);
        when(jobRepository.save(any())).thenAnswer(inv -> {
            ConversionJob j = inv.getArgument(0);
            if (j.getId() == null) j.setId(99L);
            return j;
        });

        worker.processDocxJob(10L);

        // Retry KHÔNG gọi lại DataResolver
        verifyNoInteractions(dataResolver);
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, doc.getBusinessStatus());
        assertEquals(ProcessingStatus.DOCX_STORED, doc.getProcessingStatus());
        assertEquals("documents/doc-1-a2-t2.docx", doc.getDocxS3Key());
        assertEquals(JobStatus.SUCCEEDED, job.getStatus());
        verify(outboxEventRepository).save(any(OutboxEvent.class));
    }

    @Test
    void snapshotRaceReloadsCanonicalSnapshotWhenAnotherWorkerFrozeFirst() {
        DocumentTemplate tpl = DocumentTemplate.builder()
                .id(10L).docTypeCode("LOAN_CONTRACT").versionNo(1)
                .s3Key("tpl/base.docx").checksumSha256("sha-base").build();
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-race").documentNo("LOAN-RACE").templateId(10L).docTypeCode("LOAN_CONTRACT")
                .businessRefId("LOAN-1").ownerUserId("sub-cust")
                .requestPayload(Map.of("loanAmount", 500000000))
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.QUEUED).build();
        GeneratedDocument canonicalFromOtherWorker = GeneratedDocument.builder()
                .id("doc-race")
                .snapshotPayload(Map.of("fields", Map.of("customer_name", "Canonical From Worker B"), "tables", Map.of()))
                .snapshotSha256("canonical-sha").build();
        ConversionJob job = ConversionJob.builder()
                .id(11L).documentId("doc-race").jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING).attemptCount(1).fencingToken(1L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(11L), eq(JobType.DOCX_GEN), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(11L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-race"))
                .thenReturn(Optional.of(doc))
                .thenReturn(Optional.of(canonicalFromOtherWorker));
        when(templateRepository.findById(10L)).thenReturn(Optional.of(tpl));
        when(dataResolver.supports("LOAN_CONTRACT")).thenReturn(true);
        when(dataResolver.resolve(anyString(), anyString(), anyString(), anyMap(), any())).thenReturn(
                ResolvedBusinessData.builder().documentTypeCode("LOAN_CONTRACT").businessRefId("LOAN-1")
                        .ownerUserId("sub-cust").normalizedFields(Map.of("customer_name", "Stale Worker A")).tables(Map.of()).build());
        when(documentRepository.freezeSnapshotIfAbsent(eq("doc-race"), anyMap(), anyString())).thenReturn(0);
        when(docxRenderer.render(any(DocumentModel.class))).thenReturn("docx".getBytes());
        when(storagePort.putBytes(anyString(), any(), anyString()))
                .thenReturn(StoredObjectInfo.builder().bucket("b").objectKey("k.docx").checksumSha256("s").sizeBytes(4L).build());
        when(jobRepository.completeJobIfFencingTokenMatches(eq(11L), eq(1L), any())).thenReturn(1);
        when(jobRepository.save(any())).thenAnswer(inv -> {
            ConversionJob j = inv.getArgument(0);
            if (j.getId() == null) j.setId(100L);
            return j;
        });

        worker.processDocxJob(11L);

        ArgumentCaptor<DocumentModel> modelCaptor = ArgumentCaptor.forClass(DocumentModel.class);
        verify(docxRenderer).render(modelCaptor.capture());
        assertEquals("Canonical From Worker B", modelCaptor.getValue().getVariables().get("customer_name"));
        assertEquals("canonical-sha", doc.getSnapshotSha256());
    }

    @Test
    void staleWorkerFencingTokenDiscardsResultWithoutOverwritingDocumentOrOutbox() {
        DocumentTemplate tpl = DocumentTemplate.builder()
                .id(10L).docTypeCode("LOAN_CONTRACT").versionNo(1)
                .s3Key("tpl/base.docx").checksumSha256("sha-base").build();
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-fence").documentNo("LOAN-FENCE").templateId(10L).docTypeCode("LOAN_CONTRACT")
                .businessRefId("LOAN-1").ownerUserId("sub-cust")
                .snapshotPayload(Map.of("fields", Map.of("customer_name", "A"), "tables", Map.of()))
                .snapshotSha256("sha-1")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.QUEUED).build();
        ConversionJob staleJob = ConversionJob.builder()
                .id(12L).documentId("doc-fence").jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING).attemptCount(1).fencingToken(1L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(12L), eq(JobType.DOCX_GEN), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(12L)).thenReturn(Optional.of(staleJob));
        when(documentRepository.findById("doc-fence")).thenReturn(Optional.of(doc));
        when(templateRepository.findById(10L)).thenReturn(Optional.of(tpl));
        when(docxRenderer.render(any(DocumentModel.class))).thenReturn("docx".getBytes());
        when(storagePort.putBytes(anyString(), any(), anyString()))
                .thenReturn(StoredObjectInfo.builder().bucket("b").objectKey("documents/stale-a1-t1.docx")
                        .checksumSha256("s").sizeBytes(4L).build());
        // Worker B đã chiếm lease mới (fencingToken = 2) nên Worker A (token = 1) finalize trả về 0
        when(jobRepository.completeJobIfFencingTokenMatches(eq(12L), eq(1L), any())).thenReturn(0);

        worker.processDocxJob(12L);

        assertNull(doc.getDocxS3Key());
        assertNotEquals(ProcessingStatus.DOCX_STORED, doc.getProcessingStatus());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void permanentTemplateErrorMovesDirectlyToDeadLetterWithoutRetry() {
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-err").documentNo("LOAN-ERR").templateId(999L).docTypeCode("LOAN_CONTRACT")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.QUEUED).build();
        ConversionJob job = ConversionJob.builder()
                .id(13L).documentId("doc-err").jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING).attemptCount(1).fencingToken(1L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(13L), eq(JobType.DOCX_GEN), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(13L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-err")).thenReturn(Optional.of(doc));
        when(templateRepository.findById(999L)).thenReturn(Optional.empty());

        worker.processDocxJob(13L);

        assertEquals(JobStatus.DEAD_LETTER, job.getStatus());
        assertEquals(ErrorCategory.CONFIGURATION_ERROR, job.getErrorCategory());
        assertEquals(ErrorCode.DOC_TEMPLATE_NOT_FOUND.name(), job.getLastErrorCode());
        assertEquals(ProcessingStatus.FAILED_DATA, job.getFailedStage());
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, doc.getBusinessStatus());
    }

    @Test
    void s3UploadSucceedsButDbFinalizeFailsMarksTransientRetryWithoutDocxStored() {
        DocumentTemplate tpl = DocumentTemplate.builder()
                .id(10L).docTypeCode("LOAN_CONTRACT").versionNo(1)
                .s3Key("tpl/base.docx").checksumSha256("sha-base").build();
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-db-fail").documentNo("LOAN-DBF").templateId(10L).docTypeCode("LOAN_CONTRACT")
                .businessRefId("LOAN-1").ownerUserId("sub-cust")
                .snapshotPayload(Map.of("fields", Map.of("customer_name", "A"), "tables", Map.of()))
                .snapshotSha256("sha-1")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.QUEUED).build();
        ConversionJob job = ConversionJob.builder()
                .id(14L).documentId("doc-db-fail").jobType(JobType.DOCX_GEN)
                .status(JobStatus.RUNNING).attemptCount(1).fencingToken(1L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(14L), eq(JobType.DOCX_GEN), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(14L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-db-fail")).thenReturn(Optional.of(doc));
        when(templateRepository.findById(10L)).thenReturn(Optional.of(tpl));
        when(docxRenderer.render(any(DocumentModel.class))).thenReturn("docx".getBytes());
        when(storagePort.putBytes(anyString(), any(), anyString()))
                .thenReturn(StoredObjectInfo.builder().bucket("b").objectKey("documents/db-fail-a1-t1.docx")
                        .checksumSha256("s").sizeBytes(4L).build());
        when(jobRepository.completeJobIfFencingTokenMatches(eq(14L), eq(1L), any()))
                .thenThrow(new RuntimeException("DB connection lost"));

        worker.processDocxJob(14L);

        assertEquals(ProcessingStatus.FAILED_DOCX, doc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, doc.getBusinessStatus());
        assertEquals(JobStatus.RETRY_WAIT, job.getStatus());
        assertEquals(ErrorCategory.TRANSIENT, job.getErrorCategory());
        verifyNoInteractions(outboxEventRepository);
    }
}
