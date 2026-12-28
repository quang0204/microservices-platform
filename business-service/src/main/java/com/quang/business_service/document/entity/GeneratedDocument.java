package com.quang.business_service.document.entity;

import com.quang.business_service.document.enums.DocumentBusinessStatus;
import com.quang.business_service.document.enums.ProcessingStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.Map;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name = "generated_document")
@EntityListeners(AuditingEntityListener.class)
public class GeneratedDocument {
    @Id
    String id;

    @Column(unique = true)
    String documentNo;

    @Column(unique = true)
    String idempotencyKey;

    String payloadHash;
    Long templateId;
    String docTypeCode;

    @Builder.Default
    boolean requiresApproval = true;

    String businessRefId;
    String ownerUserId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload_json", columnDefinition = "json")
    Map<String, Object> requestPayload;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "snapshot_payload_json", columnDefinition = "json")
    Map<String, Object> snapshotPayload;

    String snapshotSha256;

    @Enumerated(EnumType.STRING)
    DocumentBusinessStatus businessStatus;

    @Enumerated(EnumType.STRING)
    ProcessingStatus processingStatus;

    String docxS3Key;
    String docxChecksumSha256;
    Long docxFileSize;

    String pdfS3Key;
    String pdfChecksumSha256;
    Long pdfFileSize;
    Integer pdfPageCount;

    String rendererVersion;
    String converterVersion;
    String errorCode;

    @Column(length = 1000)
    String errorMessage;

    String correlationId;
    String createdById;
    String createdByUsername;

    String approvedById;
    String approvedByUsername;

    @Column(length = 1000)
    String approvalComment;

    LocalDateTime approvedAt;
    String releasedById;
    LocalDateTime releasedAt;

    @CreatedDate
    LocalDateTime createdAt;

    @LastModifiedDate
    LocalDateTime updatedAt;
}
