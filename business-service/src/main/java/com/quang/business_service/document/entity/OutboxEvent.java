package com.quang.business_service.document.entity;

import com.quang.business_service.document.enums.OutboxStatus;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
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
@Table(name = "outbox_event")
@EntityListeners(AuditingEntityListener.class)
public class OutboxEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    String aggregateType;
    String aggregateId;
    String topic;
    String eventKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload_json", columnDefinition = "json")
    Map<String, Object> payload;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    OutboxStatus status = OutboxStatus.PENDING;

    @Builder.Default
    int retryCount = 0;

    LocalDateTime nextRetryAt;

    @Column(length = 1000)
    String lastError;

    @CreatedDate
    LocalDateTime createdAt;

    LocalDateTime publishedAt;
}
