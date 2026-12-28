package com.quang.business_service.document.service;

import com.quang.business_service.document.dto.response.TemplateArtifactSummaryResponse;
import com.quang.business_service.document.engine.*;
import java.util.Map;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.enums.VersionStatus;
import com.quang.business_service.document.integration.DocumentStoragePort;
import com.quang.business_service.document.integration.StoredObjectInfo;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TemplateManagementServiceTest {

    @Mock DocumentTemplateRepository templateRepository;
    @Mock DocumentStoragePort storagePort;

    private TemplateManagementService service;

    @BeforeEach
    void setUp() {
        SafeRuleEvaluator safeRuleEvaluator = new SafeRuleEvaluator();
        RuleEngineRegistry registry = new RuleEngineRegistry(List.of(
                new DeclarativeRuleEvaluator(safeRuleEvaluator)));
        service = new TemplateManagementService(
                templateRepository, storagePort, new DocxSecurityValidator(),
                new DocxPlaceholderExtractor(), safeRuleEvaluator, registry, Mappers.getMapper(DocumentMapper.class));
        Jwt jwt = Jwt.withTokenValue("mock-admin").header("alg", "RS256").subject("sub-admin")
                .claim("preferred_username", "admin").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of(), "admin"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void uploadTemplateValidatesExtractsPlaceholdersAndCreatesDraftVersion() throws Exception {
        byte[] docx = createSampleDocx("Hop dong {{contract_no}} cho {{customer_name}}");

        when(templateRepository.findTopByDocTypeCodeOrderByVersionNoDesc("SECURITIES_CONTRACT"))
                .thenReturn(Optional.of(DocumentTemplate.builder().versionNo(1).build()));
        when(storagePort.putBytes(anyString(), eq(docx), anyString()))
                .thenReturn(StoredObjectInfo.builder().bucket("bank-bucket").objectKey("templates/SECURITIES_CONTRACT/v2/a.docx")
                        .checksumSha256("sha256abc").sizeBytes(docx.length).build());
        when(templateRepository.save(any(DocumentTemplate.class))).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> validConfig = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("customer_name")));
        TemplateArtifactSummaryResponse v2 = service.uploadTemplate(
                "securities_contract", "Hop dong chung khoan", null, true, "DECLARATIVE_V1", validConfig, docx, "base.docx");

        assertEquals("SECURITIES_CONTRACT", v2.getCode());
        assertEquals(2, v2.getVersionNo());
        assertEquals(VersionStatus.DRAFT, v2.getStatus());
        assertEquals(List.of("contract_no", "customer_name"), v2.getPlaceholdersOrSections());
        assertEquals("sha256abc", v2.getChecksumSha256());
    }

    @Test
    void publishTemplateArchivesPreviousPublishedAndRejectsRepublish() {
        DocumentTemplate v1 = DocumentTemplate.builder()
                .id(101L).docTypeCode("SECURITIES_CONTRACT").versionNo(1).status(VersionStatus.PUBLISHED).build();
        DocumentTemplate v2 = DocumentTemplate.builder()
                .id(102L).docTypeCode("SECURITIES_CONTRACT").versionNo(2).status(VersionStatus.DRAFT).build();

        when(templateRepository.findById(102L)).thenReturn(Optional.of(v2));
        when(templateRepository.findByDocTypeCodeAndStatus("SECURITIES_CONTRACT", VersionStatus.PUBLISHED)).thenReturn(List.of(v1));
        when(templateRepository.save(any(DocumentTemplate.class))).thenAnswer(inv -> inv.getArgument(0));

        TemplateArtifactSummaryResponse published = service.publishTemplate(102L);
        assertEquals(VersionStatus.PUBLISHED, published.getStatus());
        assertEquals(VersionStatus.ARCHIVED, v1.getStatus());

        Appexception ex = assertThrows(Appexception.class, () -> service.publishTemplate(102L));
        assertEquals(ErrorCode.DOC_TEMPLATE_IMMUTABLE, ex.getErrorCode());
    }

    @Test
    void rejectsUnknownRuleKeyAndInvalidDeclarativeConfigBeforePublish() throws Exception {
        byte[] docx = createSampleDocx("Margin {{account.holderName}}");

        // ruleKey không tồn tại -> bị từ chối
        assertEquals(ErrorCode.DOC_RULE_NOT_FOUND, assertThrows(Appexception.class, () ->
                service.uploadTemplate("MARGIN_CONTRACT", "Margin", null, true, "UNKNOWN_RULE", null, docx, "m.docx")).getErrorCode());

        // DECLARATIVE_V1 nhưng không có ruleConfig -> bị từ chối
        assertEquals(ErrorCode.VALIDATION_ERROR, assertThrows(Appexception.class, () ->
                service.uploadTemplate("MARGIN_CONTRACT", "Margin", null, true, "DECLARATIVE_V1", null, docx, "m.docx")).getErrorCode());

        // ruleConfig hợp lệ -> tạo DRAFT thành công
        Map<String, Object> validConfig = Map.of(
                "schemaVersion", "1.0",
                "dataSchema", Map.of("requiredFields", List.of("account.holderName")));
        when(templateRepository.findTopByDocTypeCodeOrderByVersionNoDesc("MARGIN_CONTRACT")).thenReturn(Optional.empty());
        when(storagePort.putBytes(anyString(), eq(docx), anyString()))
                .thenReturn(StoredObjectInfo.builder().bucket("b").objectKey("k.docx").checksumSha256("sha").sizeBytes(docx.length).build());
        when(templateRepository.save(any(DocumentTemplate.class))).thenAnswer(inv -> inv.getArgument(0));

        TemplateArtifactSummaryResponse draft = service.uploadTemplate(
                "MARGIN_CONTRACT", "Margin", null, true, "DECLARATIVE_V1", validConfig, docx, "m.docx");
        assertEquals(VersionStatus.DRAFT, draft.getStatus());
    }

    private byte[] createSampleDocx(String text) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            doc.createParagraph().createRun().setText(text);
            doc.write(bos);
            return bos.toByteArray();
        }
    }
}
