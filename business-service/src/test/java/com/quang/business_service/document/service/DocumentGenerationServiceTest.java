package com.quang.business_service.document.service;

import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.enums.VersionStatus;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DocumentGenerationServiceTest {

    @Mock DocumentTemplateRepository templateRepository;
    @Mock GeneratedDocumentRepository generatedDocumentRepository;
    @Mock ConversionJobRepository conversionJobRepository;
    @Mock OutboxEventRepository outboxEventRepository;

    private DocumentGenerationService service;

    @BeforeEach
    void setUp() {
        TransactionTemplate txTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
        service = new DocumentGenerationService(
                templateRepository, generatedDocumentRepository,
                conversionJobRepository, outboxEventRepository,
                Mappers.getMapper(DocumentMapper.class), txTemplate);
        Jwt jwt = Jwt.withTokenValue("tok").header("alg", "RS256").subject("sub-maker")
                .claim("preferred_username", "maker").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(), "maker"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void submitCreatesDocumentJobAndOutboxInSingleFlow() {
        DocumentTemplate tpl = DocumentTemplate.builder()
                .id(1L).docTypeCode("LOAN_CONTRACT").versionNo(1).status(VersionStatus.PUBLISHED).requiresApproval(true).build();
        when(generatedDocumentRepository.findByIdempotencyKey("idem-1")).thenReturn(Optional.empty());
        when(templateRepository.findFirstByDocTypeCodeAndStatusOrderByVersionNoDesc("LOAN_CONTRACT", VersionStatus.PUBLISHED))
                .thenReturn(Optional.of(tpl));
        when(generatedDocumentRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(conversionJobRepository.save(any())).thenAnswer(inv -> {
            ConversionJob j = inv.getArgument(0);
            j.setId(50L);
            return j;
        });

        GenerateDocumentResponse res = service.submitGenerationRequest(
                GenerateDocumentRequest.builder().documentTypeCode("LOAN_CONTRACT").businessRefId("LOAN-1")
                        .ownerUserId("cust-1").payload(Map.of("loanAmount", 500000000)).build(),
                "idem-1");

        assertEquals(DocumentBusinessStatus.PENDING_PROCESSING, res.getBusinessStatus());
        assertEquals(ProcessingStatus.QUEUED, res.getProcessingStatus());
        verify(outboxEventRepository).save(any(OutboxEvent.class));
    }

    @Test
    void concurrentDuplicateIdempotencyKeyReturnsExistingDocumentInsteadOf500() {
        DocumentTemplate tpl = DocumentTemplate.builder()
                .id(1L).docTypeCode("LOAN_CONTRACT").versionNo(1).status(VersionStatus.PUBLISHED).build();
        GenerateDocumentRequest req = GenerateDocumentRequest.builder()
                .documentTypeCode("LOAN_CONTRACT").businessRefId("LOAN-1")
                .ownerUserId("cust-1").payload(Map.of("loanAmount", 500000000)).build();

        when(templateRepository.findFirstByDocTypeCodeAndStatusOrderByVersionNoDesc("LOAN_CONTRACT", VersionStatus.PUBLISHED))
                .thenReturn(Optional.of(tpl));
        GeneratedDocument existingDoc = GeneratedDocument.builder()
                .id("doc-existing").idempotencyKey("idem-race").documentNo("LOAN-001")
                .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                .processingStatus(ProcessingStatus.QUEUED).build();

        when(generatedDocumentRepository.saveAndFlush(any())).thenAnswer(inv -> {
            GeneratedDocument attempted = inv.getArgument(0);
            existingDoc.setPayloadHash(attempted.getPayloadHash());
            throw new DataIntegrityViolationException("Duplicate key");
        });
        when(generatedDocumentRepository.findByIdempotencyKey("idem-race"))
                .thenReturn(Optional.empty()).thenReturn(Optional.of(existingDoc));

        GenerateDocumentResponse res = service.submitGenerationRequest(req, "idem-race");
        assertEquals("doc-existing", res.getDocumentId());
        verifyNoInteractions(outboxEventRepository);
    }

    @Test
    void sameIdempotencyKeyWithDifferentPayloadThrows409Conflict() {
        GeneratedDocument existing = GeneratedDocument.builder()
                .id("doc-1").idempotencyKey("idem-diff").payloadHash("other").build();
        when(generatedDocumentRepository.findByIdempotencyKey("idem-diff")).thenReturn(Optional.of(existing));

        Appexception ex = assertThrows(Appexception.class, () -> service.submitGenerationRequest(
                GenerateDocumentRequest.builder().documentTypeCode("LOAN_CONTRACT").businessRefId("LOAN-1")
                        .ownerUserId("cust-1").payload(Map.of("loanAmount", 999)).build(),
                "idem-diff"));
        assertEquals(ErrorCode.DOC_IDEMPOTENCY_CONFLICT, ex.getErrorCode());
    }

    @Test
    void missingOrBlankIdempotencyKeyThrowsValidationError() {
        GenerateDocumentRequest req = GenerateDocumentRequest.builder()
                .documentTypeCode("SECURITIES_CONTRACT").businessRefId("HD-1")
                .ownerUserId("cust-1").payload(Map.of("amount", 100_000_000)).build();

        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> service.submitGenerationRequest(req, null)).getErrorCode());
        assertEquals(ErrorCode.VALIDATION_ERROR,
                assertThrows(Appexception.class, () -> service.submitGenerationRequest(req, "   ")).getErrorCode());
        verifyNoInteractions(generatedDocumentRepository, outboxEventRepository);
    }
}
