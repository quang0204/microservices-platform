package com.quang.identity_service.dto.request;

import com.quang.identity_service.Enums.LeaveStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LeaveRequestCreatedEvent {
    String leaveRequestId;
    String makerId;
    String reason;
    LocalDate startTime;
    LocalDate endTime;
    String makerName;
    String makerEmail;
    LeaveStatus leaveStatus;
}
