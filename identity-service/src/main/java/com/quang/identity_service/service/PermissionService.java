package com.quang.identity_service.service;

import java.util.List;

import org.springframework.stereotype.Service;

import com.quang.identity_service.dto.PermissionRequest;
import com.quang.identity_service.dto.response.PermissionResponse;
import com.quang.identity_service.entity.Permission;
import com.quang.identity_service.mapper.Permissionmapper;
import com.quang.identity_service.reponsitory.PermisstionReponsitory;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class PermissionService {
    PermisstionReponsitory permissionReponsitory;
    Permissionmapper permissionmapper;

    public PermissionResponse create(PermissionRequest permissionRequest) {
        Permission permission = permissionmapper.toPermission(permissionRequest);
        permissionReponsitory.save(permission);
        return permissionmapper.toPermissionResponse(permission);
    }

    public List<PermissionResponse> getAll() {
        return permissionReponsitory.findAll().stream()
                .map(permission -> permissionmapper.toPermissionResponse(permission))
                .toList();
    }

    public void delete(String userId) {
        permissionReponsitory.deleteById(userId);
    }
}
