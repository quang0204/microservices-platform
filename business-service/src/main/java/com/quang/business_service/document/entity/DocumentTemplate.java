package com.quang.business_service.document.entity;

import com.quang.business_service.document.enums.VersionStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name = "document_template")
@EntityListeners(AuditingEntityListener.class)
public class DocumentTemplate {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    String docTypeCode;
    String name;
    String description;
    int versionNo;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    VersionStatus status = VersionStatus.DRAFT;

    @Builder.Default
    boolean requiresApproval = true;

    String ruleKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rule_config_json", columnDefinition = "json")
    Map<String, Object> ruleConfig;

    String s3Bucket;
    String s3Key;
    String originalFileName;
    long fileSize;
    String checksumSha256;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "placeholders_json", columnDefinition = "json")
    List<String> placeholders;

    String createdBy;
    String publishedBy;
    LocalDateTime publishedAt;

    @CreatedDate
    LocalDateTime createdAt;

    @LastModifiedDate
    LocalDateTime updatedAt;
}
