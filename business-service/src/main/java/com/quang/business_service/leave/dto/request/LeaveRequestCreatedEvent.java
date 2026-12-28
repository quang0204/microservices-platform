package com.quang.business_service.leave.dto.request;

import com.quang.business_service.leave.enums.LeaveStatus;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class LeaveRequestCreatedEvent {
    String leaveRequestId;
    String makerId;
    String makerKeycloakId;
    String reason;
    LocalDate startTime;
    LocalDate endTime;
    String makerName;
    String makerEmail;
    LeaveStatus leaveStatus;
}
