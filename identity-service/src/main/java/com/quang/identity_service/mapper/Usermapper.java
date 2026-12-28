package com.quang.identity_service.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

import com.quang.identity_service.dto.UserCreateRequest;
import com.quang.identity_service.dto.UserUpdateRequest;
import com.quang.identity_service.dto.response.UserResponse;
import com.quang.identity_service.entity.User;

@Mapper(
        componentModel = "spring",
        uses = {Rolemapper.class})
public interface Usermapper {
    @Mapping(target = "roles", ignore = true)
    User toUser(UserCreateRequest request);

    UserResponse toUserResponse(User user);

    @Mapping(target = "roles", ignore = true)
    void updateUser(@MappingTarget User user, UserUpdateRequest request);
}
