package com.quang.identity_service.service;

import java.util.HashSet;
import java.util.List;

import org.springframework.stereotype.Service;

import com.quang.identity_service.dto.RoleRequest;
import com.quang.identity_service.dto.response.RoleReponse;
import com.quang.identity_service.entity.Role;
import com.quang.identity_service.mapper.Rolemapper;
import com.quang.identity_service.reponsitory.PermisstionReponsitory;
import com.quang.identity_service.reponsitory.Rolereponsitory;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class RoleService {
    Rolereponsitory rolereponsitory;
    PermisstionReponsitory permisstionReponsitory;
    Rolemapper rolemapper;

    public RoleReponse createRole(RoleRequest roleRequest) {
        Role role = rolemapper.toRole(roleRequest);
        if (roleRequest.getPermissions() != null) {
            var permisstion = permisstionReponsitory.findAllById(roleRequest.getPermissions());
            role.setPermissions(new HashSet<>(permisstion));
        }
        role = rolereponsitory.save(role);
        return rolemapper.toRoleResponse(role);
    }

    public List<RoleReponse> getAllRoles() {
        return rolereponsitory.findAll().stream()
                .map(role -> rolemapper.toRoleResponse(role))
                .toList();
    }

    public void deleteRole(String rolename) {
        rolereponsitory.deleteById(rolename);
    }
}
