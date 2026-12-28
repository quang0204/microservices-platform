package com.quang.business_service.leave.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LeaveRequestBulkApprovalRequest {
    List<String>requestIds;
    boolean approved;
    String comment;
}
