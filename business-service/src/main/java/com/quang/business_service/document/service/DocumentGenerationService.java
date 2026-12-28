package com.quang.business_service.document.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.quang.business_service.config.KafkaTopicConfig;
import com.quang.business_service.document.dto.request.GenerateDocumentRequest;
import com.quang.business_service.document.dto.response.GenerateDocumentResponse;
import com.quang.business_service.document.entity.ConversionJob;
import com.quang.business_service.document.entity.DocumentTemplate;
import com.quang.business_service.document.entity.GeneratedDocument;
import com.quang.business_service.document.entity.OutboxEvent;
import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.JobStatus;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.OutboxStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import com.quang.business_service.document.enums.VersionStatus;
import com.quang.business_service.document.integration.S3DocumentStorageAdapter;
import com.quang.business_service.document.mapper.DocumentMapper;
import com.quang.business_service.document.repository.ConversionJobRepository;
import com.quang.business_service.document.repository.DocumentTemplateRepository;
import com.quang.business_service.document.repository.GeneratedDocumentRepository;
import com.quang.business_service.document.repository.OutboxEventRepository;
import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import com.quang.common.security.JwtUserContext;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.apache.xmlbeans.impl.xb.xsdschema.Public;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class DocumentGenerationService {

    static final ObjectMapper CANONICAL_MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    DocumentTemplateRepository templateRepository;
    GeneratedDocumentRepository generatedDocumentRepository;
    ConversionJobRepository conversionJobRepository;
    OutboxEventRepository outboxEventRepository;
    DocumentMapper documentMapper;
    TransactionTemplate transactionTemplate;
    //Tiếp nhận yêu cầu sinh tài liệu (chống gửi trùng bằng idempotency-key + ghi và outbox và đẩy vào kafka trong 1 transacsion)
    public GenerateDocumentResponse generateDocument(GenerateDocumentRequest generateDocumentRequest,String idempotencyKey) {
        if(idempotencyKey==null||idempotencyKey.isBlank())
        {
           throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
        String docTypeCode = generateDocumentRequest.getDocumentTypeCode().trim().toUpperCase(Locale.ROOT);
        String payloadHash = computePayloadHash(generateDocumentRequest, docTypeCode);
        Optional<GeneratedDocument>existing = generatedDocumentRepository.findByIdempotencyKey(idempotencyKey.trim());
        if(existing.isPresent())
        {
            return resolveIdempotentResponse(existing.get(),payloadHash);
        }
        String actorSub = JwtUserContext.currentSub();
        String actorUsername  = JwtUserContext.currentUsername();
        String traceId = MDC.get("traceId");
        //Bước 2: Tạo GeneratedDocument + ConversionJob + OutboxEvent trong 1 transaction riêng biệt.
        try{
            GeneratedDocument savedDoc = transactionTemplate.execute(status -> {
                DocumentTemplate documentTemplate = templateRepository
                        .findFirstByDocTypeCodeAndStatusOrderByVersionNoDesc(docTypeCode, VersionStatus.PUBLISHED)
                        .orElseThrow(() -> new Appexception(ErrorCode.DOC_TEMPLATE_NOT_FOUND));
                String documentId = UUID.randomUUID().toString();
                String documentNo = generateDocumentNo(docTypeCode);
                GeneratedDocument document = GeneratedDocument.builder()
                        .id(documentId)
                        .documentNo(documentNo)
                        .idempotencyKey(idempotencyKey.trim())
                        .payloadHash(payloadHash)
                        .templateId(documentTemplate.getId())
                        .docTypeCode(docTypeCode)
                        .requiresApproval(documentTemplate.isRequiresApproval())
                        .businessRefId(generateDocumentRequest.getBusinessRefId().trim())
                        .ownerUserId(generateDocumentRequest.getOwnerUserId().trim())
                        .requestPayload(generateDocumentRequest.getPayload())
                        .businessStatus(DocumentBusinessStatus.PENDING_PROCESSING)
                        .processingStatus(ProcessingStatus.QUEUED)
                        .correlationId(traceId)
                        .createdById(actorSub)
                        .createdByUsername(actorUsername)
                        .build();
                ConversionJob docxJob = conversionJobRepository.save(ConversionJob.builder()
                        .documentId(documentId)
                        .jobType(JobType.DOCX_GEN)
                        .status(JobStatus.QUEUED)
                        .attemptCount(0)
                        .maxAttempts(5)
                        .nextRetryAt(LocalDateTime.now())
                        .build());

                outboxEventRepository.save(OutboxEvent.builder()
                        .aggregateType("DOCUMENT")
                        .aggregateId(documentId)
                        .topic(KafkaTopicConfig.DOC_GENERATION_TOPIC)
                        .eventKey(documentId)
                        .payload(Map.of("documentId", documentId, "jobId", docxJob.getId()))
                        .status(OutboxStatus.PENDING)
                        .nextRetryAt(LocalDateTime.now())
                        .build());
                log.info("[SinhTàiLiệu] Đã đưa yêu cầu vào hàng đợi: documentId={}, sốHĐ={}, loại={}, correlationId={}",
                        documentId, documentNo, docTypeCode, traceId);
                return document;
            });
            return documentMapper.toDocumentResponse(savedDoc);
        }catch (Exception ex){
            GeneratedDocument generatedDocument = generatedDocumentRepository.findByIdempotencyKey(idempotencyKey.trim())
                    .orElseThrow(()-> new Appexception(ErrorCode.DOC_NOT_FOUND));
        return resolveIdempotentResponse(generatedDocument, payloadHash);
        }

    }
    private GenerateDocumentResponse resolveIdempotentResponse(GeneratedDocument generatedDocument,String payloadHash) {
        if(!generatedDocument.getPayloadHash().equals(payloadHash)){
            throw new Appexception(ErrorCode.DOC_IDEMPOTENCY_CONFLICT);
        }
        return documentMapper.toDocumentResponse(generatedDocument);
    }
    private String computePayloadHash(GenerateDocumentRequest generateDocumentReques,String docTypeCode) {
        try {
            Map<String,Object> payload = new LinkedHashMap<>();
            payload.put("docTypeCode",docTypeCode);
            payload.put("businessRefId",generateDocumentReques.getBusinessRefId());
            payload.put("ownerUserId",generateDocumentReques.getOwnerUserId());
            payload.put("payload",generateDocumentReques.getPayload());
            String jsonPayload = CANONICAL_MAPPER.writeValueAsString(payload);
            return S3DocumentStorageAdapter.sha256Hex(jsonPayload.getBytes(StandardCharsets.UTF_8));

        }catch (Exception ex){
            throw new Appexception(ErrorCode.VALIDATION_ERROR);
        }
    }
    // Xem trạng thái hiện tại của tài liệu
    public GenerateDocumentResponse getStatus(String documentId) {
        GeneratedDocument doc = generatedDocumentRepository.findById(documentId)
                .orElseThrow(() -> new Appexception(ErrorCode.DOC_NOT_FOUND));
        boolean isStaff = JwtUserContext.hasRole("ADMIN")
                || JwtUserContext.hasRole("MAKER")
                || JwtUserContext.hasRole("CHECKER");
        if (!isStaff && !JwtUserContext.isCurrentUserId(doc.getOwnerUserId())) {
            throw new Appexception(ErrorCode.UNAUTHORIZED);
        }
        return documentMapper.toDocumentResponse(doc);
    }

    public String generateDocumentNo(String docTypeCode) {
        String prefix = docTypeCode.length() > 6 ? docTypeCode.substring(0, 6) : docTypeCode;
        String date = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String rand = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        return prefix + "-" + date + "-" + rand;
    }
}
