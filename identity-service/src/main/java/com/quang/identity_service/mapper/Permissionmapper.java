package com.quang.identity_service.mapper;

import org.mapstruct.Mapper;

import com.quang.identity_service.dto.PermissionRequest;
import com.quang.identity_service.dto.response.PermissionResponse;
import com.quang.identity_service.entity.Permission;

@Mapper(componentModel = "spring")
public interface Permissionmapper {
    Permission toPermission(PermissionRequest permissionRequest);

    PermissionResponse toPermissionResponse(Permission permission);
}
