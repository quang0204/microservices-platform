package com.quang.identity_service.controller;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.UserCreateRequest;
import com.quang.identity_service.dto.UserUpdateRequest;
import com.quang.identity_service.dto.response.UserResponse;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.service.Userservice;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;

@RestController
@RequiredArgsConstructor
@RequestMapping("/user")
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class UserController {
    Userservice userservice;

    @PostMapping
    ApiResponse<UserResponse> createUser(@Valid @RequestBody UserCreateRequest request) {
        return ApiResponse.<UserResponse>builder()
                .code(1000)
                .result(userservice.createUser(request)).build();
    }

    @GetMapping
    List<User> getUser() {
        return userservice.getUser();
    }

    @GetMapping("/Myinfo")
    ApiResponse<UserResponse> getMyinfo() {
        return ApiResponse.<UserResponse>builder()
                .code(1000)
                .result(userservice.getMyinfo())
                .build();
    }

    @GetMapping("/{userId}")
    ApiResponse<UserResponse> GetUserById(@PathVariable("userId") String userId) {
        return ApiResponse.<UserResponse>builder()
                .code(1000)
                .result(userservice.getUserById(userId))
                .build();
    }

    @PutMapping("/{userId}")
    ApiResponse<User> UpdateUserById(@PathVariable String userId, @RequestBody UserUpdateRequest request) {
        return ApiResponse.<User>builder()
                .code(1000)
                .result(userservice.updateUserById(userId, request))
                .build();
    }

    @DeleteMapping("/{userId}")
    String DeleteUserById(@PathVariable String userId) {
        userservice.deleteUserById(userId);
        return "User deleted successfully";
    }
}
