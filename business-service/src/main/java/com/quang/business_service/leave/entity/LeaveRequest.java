package com.quang.business_service.leave.entity;

import com.quang.business_service.leave.enums.LeaveStatus;
import com.quang.business_service.leave.enums.LeaveType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name = "leave_request")
@EntityListeners(AuditingEntityListener.class)
public class LeaveRequest {
    @Id
    String id;

    // Lưu ID (Keycloak sub hoặc legacy userId) + username snapshot để tách hẳn DB khỏi identity-service
    @Column(name = "maker_id", length = 64)
    String makerId;

    @Column(name = "maker_username", length = 255)
    String makerUsername;

    @Column(name = "checker_id", length = 64)
    String checkerId;

    @Column(name = "checker_username", length = 255)
    String checkerUsername;

    LocalDate startTime;
    LocalDate endTime;

    @Column(columnDefinition = "TEXT")
    String reason;

    @Enumerated(EnumType.STRING)
    LeaveStatus status;

    @Enumerated(EnumType.STRING)
    LeaveType leaveType;

    @Column(columnDefinition = "TEXT")
    String comment;

    @CreatedBy
    @Column(name = "created_by_id", length = 64)
    String createdById;

    @LastModifiedBy
    @Column(name = "updated_by_id", length = 64)
    String updatedById;

    @CreatedDate
    LocalDateTime createdAt;

    @LastModifiedDate
    LocalDateTime updatedAt;
}
