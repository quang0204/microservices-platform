package com.quang.business_service.leave.dto.response;

import com.quang.business_service.leave.enums.LeaveStatus;
import com.quang.business_service.leave.dto.response.UserSummaryResponse;
import com.quang.business_service.leave.enums.LeaveType;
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
