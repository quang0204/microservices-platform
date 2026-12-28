package com.quang.business_service.document.entity;

import com.quang.business_service.document.enums.ErrorCategory;
import com.quang.business_service.document.enums.JobStatus;
import com.quang.business_service.document.enums.JobType;
import com.quang.business_service.document.enums.ProcessingStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name = "conversion_job")
@EntityListeners(AuditingEntityListener.class)
public class ConversionJob {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    String documentId;

    @Enumerated(EnumType.STRING)
    JobType jobType;

    @Enumerated(EnumType.STRING)
    JobStatus status;

    @Builder.Default
    int attemptCount = 0;

    @Builder.Default
    int maxAttempts = 5;

    @Builder.Default
    long fencingToken = 0L;

    LocalDateTime nextRetryAt;
    String leaseOwner;
    LocalDateTime leaseUntil;

    @Enumerated(EnumType.STRING)
    ErrorCategory errorCategory;

    @Enumerated(EnumType.STRING)
    ProcessingStatus failedStage;

    String lastErrorCode;

    @Column(length = 1000)
    String lastError;

    @CreatedDate
    LocalDateTime createdAt;

    @LastModifiedDate
    LocalDateTime updatedAt;
}
