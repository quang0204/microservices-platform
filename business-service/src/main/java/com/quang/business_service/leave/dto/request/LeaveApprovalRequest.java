package com.quang.business_service.leave.dto.request;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE)
public class LeaveApprovalRequest {
    boolean approved; // true : duyệt false : từ chối
    String comment;   //ghi chú
}
