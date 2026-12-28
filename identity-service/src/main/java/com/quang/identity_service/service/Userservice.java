package com.quang.identity_service.service;

import java.util.HashSet;
import java.util.List;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PostAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.quang.identity_service.dto.UserCreateRequest;
import com.quang.identity_service.dto.UserUpdateRequest;
import com.quang.identity_service.dto.response.UserResponse;
import com.quang.identity_service.entity.Role;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.mapper.Usermapper;
import com.quang.identity_service.reponsitory.Rolereponsitory;
import com.quang.identity_service.reponsitory.UserReponsitory;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class Userservice {
    UserReponsitory userReponsitory;
    Rolereponsitory rolereponsitory;
    Usermapper usermapper;
    PasswordEncoder passwordEncoder;

    public UserResponse createUser(UserCreateRequest request) {
        User user = usermapper.toUser(request);
        user.setPassword(passwordEncoder.encode(user.getPassword()));
        HashSet<Role> roles = new HashSet<>();
        rolereponsitory.findById("MAKER").ifPresent(roles::add);
        user.setRoles(roles);
        try{
            user = userReponsitory.save(user);
            log.info("Creating user {}", user);
        }catch(DataIntegrityViolationException ex){
            throw new Appexception(ErrorCode.USER_EXIT);
        }
        return  usermapper.toUserResponse(user);
    }

    public List<User> getUser() {
        log.info("Getting users");
        return userReponsitory.findAll();
    }

    public UserResponse getMyinfo() {
        var context = SecurityContextHolder.getContext();
        var authentication = context.getAuthentication();
        if (authentication == null) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        String username = authentication.getName();
        User user =userReponsitory.findByName(username).orElseThrow(() -> new Appexception(ErrorCode.UNAUTHENTICATED));
        return usermapper.toUserResponse(user);
    }

    private User getUserEntity(String userId) {
        return userReponsitory.findById(userId).orElseThrow(() -> new RuntimeException("User not found"));
    }

    public UserResponse getUserById(String userId) {
        log.info("Getting user by id: {}", userId);
        return usermapper.toUserResponse(
                userReponsitory.findById(userId).orElseThrow(() -> new RuntimeException("User not found")));
    }

    @PostAuthorize("returnObject.name == authentication.name")
    public User updateUserById(String userId, UserUpdateRequest request) {
        User user = getUserEntity(userId);
        usermapper.updateUser(user, request);
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        if (request.getRoles() != null) {
            var roles = rolereponsitory.findAllById(request.getRoles());
            user.setRoles(new HashSet<>(roles));
        }
        log.info("Updating user {}", user);
        return userReponsitory.save(user);
    }

    public void deleteUserById(String userId) {
        User user = getUserEntity(userId);
        log.info("Deleting user {}", user);
        userReponsitory.deleteById(userId);
    }
}
