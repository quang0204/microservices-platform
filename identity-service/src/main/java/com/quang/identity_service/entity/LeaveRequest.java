package com.quang.identity_service.entity;

import com.quang.identity_service.Enums.LeaveStatus;
import com.quang.identity_service.Enums.LeaveType;
import jakarta.persistence.*;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@FieldDefaults(level = AccessLevel.PRIVATE)
@AllArgsConstructor
@NoArgsConstructor
@Builder
@Entity
@Table(name ="leave_request")
@EntityListeners(AuditingEntityListener.class)
public class LeaveRequest {
    @Id
    String id;

    @ManyToOne
    User maker;

    @ManyToOne
    User checker;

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
    @ManyToOne
    User createdBy;

    @LastModifiedBy
    @ManyToOne
    User updatedBy;

    @CreatedDate
    LocalDateTime createdAt;

    @LastModifiedDate
    LocalDateTime updatedAt;
}
