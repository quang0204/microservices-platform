package com.quang.business_service.document.service;

import com.quang.business_service.document.controller.DocumentController;
import com.quang.business_service.document.dto.response.DocumentDownloadResponse;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.engine.DocumentStateMachine;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.enums.ArtifactType;
import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.lang.reflect.Method;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentApprovalAndDownloadTest {

    @Mock GeneratedDocumentRepository documentRepository;
    @Mock DocumentStoragePort storagePort;
    @Mock DocumentAuditService auditService;

    private DocumentApprovalService approvalService;
    private DocumentDownloadService downloadService;

    @BeforeEach
    void setUp() {
        DocumentMapper mapper = Mappers.getMapper(DocumentMapper.class);
        approvalService = new DocumentApprovalService(
                documentRepository, new DocumentStateMachine(), auditService, mapper);
        downloadService = new DocumentDownloadService(
                documentRepository, storagePort, auditService, mapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void makerCannotApproveOwnDocumentAndReleaseForbidsMakerRole() throws Exception {
        setJwt("sub-maker", "maker_quang", "ROLE_CHECKER");
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-1").documentNo("LOAN-1").createdById("sub-maker")
                .businessStatus(DocumentBusinessStatus.READY_FOR_APPROVAL)
                .processingStatus(ProcessingStatus.COMPLETED).build();
        when(documentRepository.findById("doc-1")).thenReturn(Optional.of(doc));

        Appexception ex = assertThrows(Appexception.class, () -> approvalService.approve("doc-1", "Self approve"));
        assertEquals(ErrorCode.DOC_APPROVAL_SELF_FORBIDDEN, ex.getErrorCode());

        // Kiểm tra RBAC trên endpoint release: không cho phép MAKER tự phát hành
        Method releaseMethod = DocumentController.class.getDeclaredMethod("release", String.class);
        PreAuthorize preAuth = releaseMethod.getAnnotation(PreAuthorize.class);
        assertNotNull(preAuth);
        assertFalse(preAuth.value().contains("MAKER"));
        assertTrue(preAuth.value().contains("CHECKER"));
    }

    @Test
    void checkerApprovesRejectsAndReleasesDocumentWithAuditLog() {
        setJwt("sub-checker", "checker_hoa", "ROLE_CHECKER");
        GeneratedDocument doc = GeneratedDocument.builder()
                .id("doc-2").documentNo("LOAN-2").createdById("sub-maker").createdByUsername("maker_quang")
                .businessStatus(DocumentBusinessStatus.READY_FOR_APPROVAL)
                .processingStatus(ProcessingStatus.COMPLETED).build();
        when(documentRepository.findById("doc-2")).thenReturn(Optional.of(doc));

        GenerateDocumentResponse approved = approvalService.approve("doc-2", "Verified");
        assertEquals(DocumentBusinessStatus.APPROVED, approved.getBusinessStatus());
        assertEquals(ProcessingStatus.COMPLETED, approved.getProcessingStatus());
        assertEquals("sub-checker", doc.getApprovedById());
        assertEquals("Verified", doc.getApprovalComment());

        GenerateDocumentResponse released = approvalService.release("doc-2");
        assertEquals(DocumentBusinessStatus.RELEASED, released.getBusinessStatus());
        verify(auditService).record(eq("DOCUMENT_APPROVED"), eq("DOCUMENT"), eq("doc-2"), anyMap());
        verify(auditService).record(eq("DOCUMENT_RELEASED"), eq("DOCUMENT"), eq("doc-2"), anyMap());

        // Kiểm tra reject độc lập không làm thay đổi processingStatus
        GeneratedDocument docReject = GeneratedDocument.builder()
                .id("doc-reject").documentNo("LOAN-R").createdById("sub-maker")
                .businessStatus(DocumentBusinessStatus.READY_FOR_APPROVAL)
                .processingStatus(ProcessingStatus.COMPLETED).build();
        when(documentRepository.findById("doc-reject")).thenReturn(Optional.of(docReject));
        GenerateDocumentResponse rejected = approvalService.reject("doc-reject", "Sai lãi suất");
        assertEquals(DocumentBusinessStatus.REJECTED, rejected.getBusinessStatus());
        assertEquals(ProcessingStatus.COMPLETED, rejected.getProcessingStatus());
        verify(auditService).record(eq("DOCUMENT_REJECTED"), eq("DOCUMENT"), eq("doc-reject"), anyMap());
    }

    @Test
    void customerCannotDownloadUnreleasedOrOtherCustomersDocument() {
        setJwt("sub-cust-1", "cust1", "ROLE_CUSTOMER");
        when(documentRepository.findById("doc-3")).thenReturn(Optional.of(
                GeneratedDocument.builder().id("doc-3").ownerUserId("sub-cust-1")
                        .businessStatus(DocumentBusinessStatus.APPROVED).build()));
        assertEquals(ErrorCode.DOC_NOT_RELEASED,
                assertThrows(Appexception.class, () -> downloadService.getDownloadUrl("doc-3", ArtifactType.PDF)).getErrorCode());

        when(documentRepository.findById("doc-4")).thenReturn(Optional.of(
                GeneratedDocument.builder().id("doc-4").ownerUserId("sub-cust-2")
                        .businessStatus(DocumentBusinessStatus.RELEASED).build()));
        assertEquals(ErrorCode.UNAUTHORIZED,
                assertThrows(Appexception.class, () -> downloadService.getDownloadUrl("doc-4", ArtifactType.PDF)).getErrorCode());
    }

    @Test
    void customerDownloadsReleasedDocumentViaPresignedUrlWithAudit() throws Exception {
        setJwt("sub-cust-1", "cust1", "ROLE_CUSTOMER");
        GeneratedDocument released = GeneratedDocument.builder()
                .id("doc-5").documentNo("LOAN-2026-005").ownerUserId("sub-cust-1")
                .businessStatus(DocumentBusinessStatus.RELEASED)
                .processingStatus(ProcessingStatus.COMPLETED)
                .pdfS3Key("documents/LOAN/sub-cust-1/LOAN-2026-005-a1-t1.pdf")
                .pdfChecksumSha256("sha-pdf-5")
                .pdfFileSize(12345L)
                .pdfPageCount(4)
                .build();

        when(documentRepository.findById("doc-5")).thenReturn(Optional.of(released));
        when(storagePort.generatePresignedDownloadUrl(eq(released.getPdfS3Key()), eq("LOAN-2026-005.pdf"), any(Duration.class)))
                .thenReturn(URI.create("https://s3.bank.local/presigned-pdf").toURL());

        DocumentDownloadResponse res = downloadService.getDownloadUrl("doc-5", ArtifactType.PDF);
        assertEquals("https://s3.bank.local/presigned-pdf", res.getPresignedUrl());
        assertEquals("sha-pdf-5", res.getChecksumSha256());
        assertEquals(4, res.getPageCount());
        verify(auditService).record(eq("DOCUMENT_DOWNLOADED"), eq("DOCUMENT"), eq("doc-5"), anyMap());
    }

    private void setJwt(String sub, String username, String... roles) {
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "RS256").subject(sub)
                .claim("preferred_username", username).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        List<SimpleGrantedAuthority> authorities = java.util.Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, authorities, username));
    }
}
