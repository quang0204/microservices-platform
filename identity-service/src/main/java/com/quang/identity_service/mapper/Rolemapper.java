package com.quang.identity_service.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.quang.identity_service.dto.RoleRequest;
import com.quang.identity_service.dto.response.RoleReponse;
import com.quang.identity_service.entity.Role;

@Mapper(componentModel = "spring", uses = Permissionmapper.class)
public interface Rolemapper {
    @Mapping(target = "permissions", ignore = true)
    Role toRole(RoleRequest roleRequest);

    RoleReponse toRoleResponse(Role role);
}
