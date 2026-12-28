package com.quang.business_service.document.worker;

import com.quang.business_service.document.engine.DocumentStateMachine;
import com.quang.business_service.document.engine.PdfValidator;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.*;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.PdfConverterPort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.business_service.document.service.DocumentAuditService;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PdfConversionWorkerTest {

    @Mock GeneratedDocumentRepository documentRepository;
    @Mock ConversionJobRepository jobRepository;
    @Mock OutboxEventRepository outboxEventRepository;
    @Mock DocumentStoragePort storagePort;
    @Mock PdfConverterPort pdfConverterPort;
    @Mock DocumentAuditService auditService;

    private PdfConversionWorker worker;

    @BeforeEach
    void setUp() {
        worker = new PdfConversionWorker(
                documentRepository, jobRepository, outboxEventRepository,
                storagePort, pdfConverterPort, new PdfValidator(), new DocumentStateMachine(), auditService, 2);
    }

    @Test
    void gotenbergTimeoutRetriesWithBackoffKeepsDocxIntactAndSucceedsOnRetry() throws Exception {
        byte[] docxBytes = "valid-docx-bytes".getBytes(StandardCharsets.UTF_8);
        String docxSha = S3DocumentStorageAdapter.sha256Hex(docxBytes);
        byte[] validPdf = createValidPdf();

        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-1").documentNo("LOAN-2026-001").docTypeCode("LOAN_CONTRACT").requiresApproval(true)
                .ownerUserId("sub-1")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.DOCX_STORED)
                .docxS3Key("documents/LOAN_CONTRACT/sub-1/LOAN-2026-001-a1-t1.docx")
                .docxChecksumSha256(docxSha)
                .build();
        ConversionJob job = ConversionJob.builder()
                .id(10L).documentId("doc-1").jobType(JobType.PDF_CONVERT)
                .status(JobStatus.QUEUED).attemptCount(0).fencingToken(0L).maxAttempts(5).nextRetryAt(LocalDateTime.now()).build();

        when(jobRepository.tryClaimJob(eq(10L), eq(JobType.PDF_CONVERT), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    job.setStatus(JobStatus.RUNNING);
                    job.setAttemptCount(job.getAttemptCount() + 1);
                    job.setFencingToken(job.getFencingToken() + 1);
                    return 1;
                });
        when(jobRepository.findById(10L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-1")).thenReturn(Optional.of(doc));
        when(storagePort.getBytes(doc.getDocxS3Key())).thenReturn(docxBytes);
        when(pdfConverterPort.engineVersion()).thenReturn("gotenberg-libreoffice:8");
        when(pdfConverterPort.convertDocxToPdf(eq(docxBytes), anyString()))
                .thenThrow(new Appexception(ErrorCode.DOC_PDF_CONVERSION_FAILED))
                .thenReturn(validPdf);
        when(storagePort.putBytes(anyString(), eq(validPdf), eq("application/pdf")))
                .thenReturn(StoredObjectInfo.builder().bucket("bank-docs").objectKey("documents/LOAN-2026-001-a2-t2.pdf")
                        .checksumSha256("pdf-sha").sizeBytes(validPdf.length).contentType("application/pdf").build());
        when(jobRepository.completeJobIfFencingTokenMatches(eq(10L), eq(2L), any())).thenReturn(1);

        worker.processPdfJob(10L);
        assertEquals(ProcessingStatus.FAILED_CONVERSION, doc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, doc.getBusinessStatus());
        assertEquals(JobStatus.RETRY_WAIT, job.getStatus());
        assertEquals(ErrorCategory.TRANSIENT, job.getErrorCategory());
        assertEquals(ProcessingStatus.FAILED_CONVERSION, job.getFailedStage());
        assertEquals("documents/LOAN_CONTRACT/sub-1/LOAN-2026-001-a1-t1.docx", doc.getDocxS3Key());

        job.setStatus(JobStatus.QUEUED);
        worker.processPdfJob(10L);
        assertEquals(ProcessingStatus.COMPLETED, doc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.READY_FOR_APPROVAL, doc.getBusinessStatus());
        assertEquals(JobStatus.SUCCEEDED, job.getStatus());
        assertEquals("documents/LOAN-2026-001-a2-t2.pdf", doc.getPdfS3Key());
        assertEquals(1, doc.getPdfPageCount());
    }

    @Test
    void autoApprovedAfterPdfValidationRecordsSystemAuditAndBasis() throws Exception {
        byte[] docxBytes = "valid-docx-bytes".getBytes(StandardCharsets.UTF_8);
        String docxSha = S3DocumentStorageAdapter.sha256Hex(docxBytes);
        byte[] validPdf = createValidPdf();

        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-auto").documentNo("LOAN-AUTO-1").templateId(77L).docTypeCode("LOAN_CONTRACT")
                .requiresApproval(false).ownerUserId("sub-1")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.DOCX_STORED)
                .docxS3Key("documents/auto.docx").docxChecksumSha256(docxSha).build();
        ConversionJob job = ConversionJob.builder()
                .id(20L).documentId("doc-auto").jobType(JobType.PDF_CONVERT)
                .status(JobStatus.RUNNING).attemptCount(1).fencingToken(1L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(20L), eq(JobType.PDF_CONVERT), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(20L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-auto")).thenReturn(Optional.of(doc));
        when(storagePort.getBytes("documents/auto.docx")).thenReturn(docxBytes);
        when(pdfConverterPort.engineVersion()).thenReturn("gotenberg-libreoffice:8");
        when(pdfConverterPort.convertDocxToPdf(eq(docxBytes), anyString())).thenReturn(validPdf);
        when(storagePort.putBytes(anyString(), eq(validPdf), eq("application/pdf")))
                .thenReturn(StoredObjectInfo.builder().bucket("bank-docs").objectKey("documents/auto-a1-t1.pdf")
                        .checksumSha256("pdf-sha").sizeBytes(validPdf.length).contentType("application/pdf").build());
        when(jobRepository.completeJobIfFencingTokenMatches(eq(20L), eq(1L), any())).thenReturn(1);

        worker.processPdfJob(20L);

        assertEquals(ProcessingStatus.COMPLETED, doc.getProcessingStatus());
        assertEquals(DocumentBusinessStatus.APPROVED, doc.getBusinessStatus());
        assertEquals("SYSTEM", doc.getApprovedById());
        assertEquals("AUTO_APPROVED", doc.getApprovalComment());
        verify(auditService).recordSystem(eq("DOCUMENT_AUTO_APPROVED"), eq("DOCUMENT"), eq("doc-auto"), argThat(m ->
                "AUTO_APPROVED".equals(m.get("approvalReason"))
                        && "TEMPLATE_REQUIRES_APPROVAL_FALSE".equals(m.get("approvalBasis"))
                        && Long.valueOf(77L).equals(m.get("templateId"))));
    }

    @Test
    void stalePdfWorkerFencingTokenDiscardsResultWithoutApprovingDocument() throws Exception {
        byte[] docxBytes = "valid-docx-bytes".getBytes(StandardCharsets.UTF_8);
        String docxSha = S3DocumentStorageAdapter.sha256Hex(docxBytes);
        byte[] validPdf = createValidPdf();

        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-stale-pdf").documentNo("LOAN-STALE").docTypeCode("LOAN_CONTRACT")
                .requiresApproval(false).ownerUserId("sub-1")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.DOCX_STORED)
                .docxS3Key("documents/stale.docx").docxChecksumSha256(docxSha).build();
        ConversionJob job = ConversionJob.builder()
                .id(21L).documentId("doc-stale-pdf").jobType(JobType.PDF_CONVERT)
                .status(JobStatus.RUNNING).attemptCount(1).fencingToken(1L).maxAttempts(5).build();

        when(jobRepository.tryClaimJob(eq(21L), eq(JobType.PDF_CONVERT), anyString(), any(), any())).thenReturn(1);
        when(jobRepository.findById(21L)).thenReturn(Optional.of(job));
        when(documentRepository.findById("doc-stale-pdf")).thenReturn(Optional.of(doc));
        when(storagePort.getBytes("documents/stale.docx")).thenReturn(docxBytes);
        when(pdfConverterPort.convertDocxToPdf(eq(docxBytes), anyString())).thenReturn(validPdf);
        when(storagePort.putBytes(anyString(), eq(validPdf), eq("application/pdf")))
                .thenReturn(StoredObjectInfo.builder().bucket("bank-docs").objectKey("documents/stale-a1-t1.pdf")
                        .checksumSha256("pdf-sha").sizeBytes(validPdf.length).contentType("application/pdf").build());
        when(jobRepository.completeJobIfFencingTokenMatches(eq(21L), eq(1L), any())).thenReturn(0);

        worker.processPdfJob(21L);

        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, doc.getBusinessStatus());
        assertNull(doc.getPdfS3Key());
        verifyNoInteractions(auditService);
    }

    private byte[] createValidPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(bos);
            return bos.toByteArray();
        }
    }
}
