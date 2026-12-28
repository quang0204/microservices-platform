package com.quang.identity_service.mapper;

import com.quang.identity_service.dto.response.LeaveRequestReponse;
import com.quang.identity_service.dto.response.UserSummaryResponse;
import com.quang.identity_service.entity.LeaveRequest;
import com.quang.identity_service.entity.User;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface LeaveRequestMapper {
    @Mapping(target = "makerUsername", source = "maker.name")
    @Mapping(target = "checkerUsername", source = "checker.name")
    LeaveRequestReponse toResponse(LeaveRequest leaveRequest);
    UserSummaryResponse toUserSummary(User user);
}
