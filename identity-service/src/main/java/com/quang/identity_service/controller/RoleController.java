package com.quang.identity_service.controller;

import java.util.List;

import org.springframework.web.bind.annotation.*;

import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.RoleRequest;
import com.quang.identity_service.dto.response.RoleReponse;
import com.quang.identity_service.service.RoleService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;

@RestController
@RequiredArgsConstructor
@RequestMapping("/role")
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class RoleController {
    RoleService roleService;

    @PostMapping
    ApiResponse<RoleReponse> createRole(@RequestBody RoleRequest roleRequest) {
        return ApiResponse.<RoleReponse>builder()
                .result(roleService.createRole(roleRequest))
                .build();
    }

    @GetMapping
    ApiResponse<List<RoleReponse>> getAllRoles() {
        return ApiResponse.<List<RoleReponse>>builder()
                .result(roleService.getAllRoles())
                .build();
    }

    @DeleteMapping("/{permissionrole}")
    ApiResponse<Void> delerole(@PathVariable String permissionrole) {
        roleService.deleteRole(permissionrole);
        return ApiResponse.<Void>builder().build();
    }
}
