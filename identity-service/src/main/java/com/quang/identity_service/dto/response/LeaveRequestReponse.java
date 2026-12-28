package com.quang.identity_service.dto.response;

import com.quang.identity_service.Enums.LeaveStatus;
import com.quang.identity_service.Enums.LeaveType;
import lombok.*;
import lombok.experimental.FieldDefaults;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class LeaveRequestReponse {
    String id;
    String makerUsername;
    String checkerUsername;
    LocalDate startTime;
    LocalDate endTime;
    String reason;
    LeaveStatus status;
    LeaveType leaveType;
    String checkerComment;
    UserSummaryResponse createdBy;
    UserSummaryResponse updatedBy;
    LocalDateTime createdAt;
    LocalDateTime updatedAt;
}
