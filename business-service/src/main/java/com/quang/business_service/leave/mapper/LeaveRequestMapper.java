package com.quang.business_service.leave.mapper;

import com.quang.business_service.leave.dto.response.LeaveRequestReponse;
import com.quang.business_service.leave.dto.response.UserSummaryResponse;
import com.quang.business_service.leave.entity.LeaveRequest;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface LeaveRequestMapper {

    @Mapping(target = "checkerComment", source = "comment")
    @Mapping(target = "createdBy", expression = "java(toSummary(leaveRequest.getCreatedById(), leaveRequest.getMakerUsername()))")
    @Mapping(target = "updatedBy", expression = "java(toSummary(leaveRequest.getUpdatedById(), leaveRequest.getCheckerUsername()))")
    LeaveRequestReponse toResponse(LeaveRequest leaveRequest);

    default UserSummaryResponse toSummary(String id, String username) {
        if (id == null && username == null) {
            return null;
        }
        return UserSummaryResponse.builder()
                .id(id)
                .name(username)
                .build();
    }
}
