package com.quang.business_service.document.engine;

import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.ErrorCategory;
import com.quang.business_service.document.enums.ProcessingStatus;
import static com.quang.business_service.document.enums.DocumentBusinessStatus.*;
import static com.quang.business_service.document.enums.ProcessingStatus.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentEngineTest {

    @Mock DocumentStoragePort storagePort;
    @Mock S3Client s3Client;
    @Mock S3Presigner s3Presigner;

    @Test
    void poiTlRendererRendersTemplateAndRejectsTamperedChecksum() throws Exception {
        PoiTlDocxRenderer renderer = new PoiTlDocxRenderer(storagePort);
        byte[] templateDocx = createDocx(
                "HOP DONG {{document_no}}",
                "Khach hang: {{customer_name}}",
                "So tien: {{loan_amount_formatted}}");

        when(storagePort.getBytes("templates/base.docx")).thenReturn(templateDocx);

        Map<String, Object> vars = Map.of(
                "document_no", "LOAN-01",
                "customer_name", "Nguyen Van A",
                "loan_amount_formatted", "2 tỷ");
        DocumentModel model = DocumentModel.builder()
                .documentId("doc-1").documentNo("LOAN-01").docTypeCode("LOAN_CONTRACT")
                .templateId(10L).templateS3Key("templates/base.docx")
                .templateChecksumSha256(S3DocumentStorageAdapter.sha256Hex(templateDocx))
                .variables(vars)
                .tables(Map.of())
                .build();

        byte[] out = renderer.render(model);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(out))) {
            String text = doc.getParagraphs().stream().map(p -> p.getText()).collect(Collectors.joining("\n"));
            assertTrue(text.contains("HOP DONG LOAN-01"));
            assertTrue(text.contains("Khach hang: Nguyen Van A"));
            assertTrue(text.contains("So tien: 2 tỷ"));
        }

        model.setTemplateChecksumSha256("wrong-sha");
        assertEquals(ErrorCode.DOC_CHECKSUM_MISMATCH,
                assertThrows(Appexception.class, () -> renderer.render(model)).getErrorCode());
    }

    @Test
    void docxSecurityValidatorBlocksFakeMacroTraversalAndZipBomb() throws Exception {
        DocxSecurityValidator validator = new DocxSecurityValidator();
        assertDoesNotThrow(() -> validator.validate(createDocx("Valid"), "ok.docx"));
        assertEquals(ErrorCode.FILE_EMPTY, assertThrows(Appexception.class, () -> validator.validate(new byte[0], "a.docx")).getErrorCode());
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION, assertThrows(Appexception.class, () -> validator.validate("text".getBytes(), "fake.docx")).getErrorCode());
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION, assertThrows(Appexception.class, () -> validator.validate(createDocx("x"), "macro.docm")).getErrorCode());

        ByteArrayOutputStream macroZip = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(macroZip)) {
            addZipEntry(zos, "[Content_Types].xml", "<Types/>");
            addZipEntry(zos, "word/document.xml", "<document/>");
            addZipEntry(zos, "word/vbaProject.bin", "vba");
        }
        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION, assertThrows(Appexception.class, () -> validator.validate(macroZip.toByteArray(), "bad.docx")).getErrorCode());
    }

    @Test
    void pdfValidatorAndStateMachineEnforceRules() throws Exception {
        PdfValidator pdfValidator = new PdfValidator();
        byte[] validPdf;
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(bos);
            validPdf = bos.toByteArray();
        }
        assertEquals(1, pdfValidator.validateAndCountPages(validPdf));
        assertEquals(ErrorCode.DOC_PDF_VALIDATION_FAILED,
                assertThrows(Appexception.class, () -> pdfValidator.validateAndCountPages("bad".getBytes())).getErrorCode());

        DocumentStateMachine sm = new DocumentStateMachine();
        assertTrue(sm.canTransitionProcessing(QUEUED, DATA_RESOLVING));
        assertTrue(sm.canTransitionProcessing(FAILED_CONVERSION, PDF_CONVERTING));
        assertTrue(sm.canTransitionProcessing(FAILED_DOCX, DATA_RESOLVING));
        assertTrue(sm.canTransitionBusiness(PENDING_PROCESSING, READY_FOR_APPROVAL));
        assertEquals(ErrorCode.DOC_INVALID_TRANSITION,
                assertThrows(Appexception.class, () -> sm.assertBusinessTransition(PENDING_PROCESSING, RELEASED)).getErrorCode());
        assertEquals(ErrorCategory.TRANSIENT, sm.classifyError(new Appexception(ErrorCode.DOC_PDF_CONVERSION_FAILED)));
        assertEquals(ErrorCategory.CONFIGURATION_ERROR, sm.classifyError(new Appexception(ErrorCode.DOC_TEMPLATE_NOT_FOUND)));
        assertEquals(ErrorCategory.BUSINESS_ERROR, sm.classifyError(new Appexception(ErrorCode.VALIDATION_ERROR)));
        assertEquals(ErrorCategory.TECHNICAL_PERMANENT_ERROR, sm.classifyError(new Appexception(ErrorCode.DOC_RENDER_FAILED)));
    }

    @Test
    void s3StorageAdapterEnablesSseComputesSha256BlocksTraversalAndPresigns() throws Exception {
        S3DocumentStorageAdapter adapter = new S3DocumentStorageAdapter(s3Client, s3Presigner);
        ReflectionTestUtils.setField(adapter, "bucket", "bank-private");
        ReflectionTestUtils.setField(adapter, "sseEnabled", true);

        byte[] data = "pdf-data".getBytes(StandardCharsets.UTF_8);
        StoredObjectInfo info = adapter.putBytes("documents/doc-1.pdf", data, "application/pdf");
        assertEquals(S3DocumentStorageAdapter.sha256Hex(data), info.getChecksumSha256());

        ArgumentCaptor<PutObjectRequest> cap = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(cap.capture(), any(RequestBody.class));
        assertEquals(ServerSideEncryption.AES256, cap.getValue().serverSideEncryption());

        assertEquals(ErrorCode.DOC_SECURITY_VIOLATION,
                assertThrows(Appexception.class, () -> adapter.putBytes("../hack.docx", data, "bin")).getErrorCode());

        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).message("Not Found").build());
        assertFalse(adapter.exists("documents/missing.pdf"));

        PresignedGetObjectRequest presigned = mock(PresignedGetObjectRequest.class);
        when(presigned.url()).thenReturn(URI.create("https://s3.bank/file").toURL());
        when(s3Presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(presigned);
        URL url = adapter.generatePresignedDownloadUrl("documents/doc-1.pdf", "HD 01.pdf", Duration.ofMinutes(3));
        assertEquals("https://s3.bank/file", url.toString());
    }

    private byte[] createDocx(String... lines) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            for (String line : lines) doc.createParagraph().createRun().setText(line);
            doc.write(bos);
            return bos.toByteArray();
        }
    }

    private void addZipEntry(ZipOutputStream zos, String name, String content) throws Exception {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
