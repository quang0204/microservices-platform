package com.quang.identity_service.controller;

import java.text.ParseException;

import com.quang.identity_service.dto.request.RefreshTokenRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nimbusds.jose.JOSEException;
import com.quang.identity_service.dto.response.ApiResponse;
import com.quang.identity_service.dto.request.AuthenticationRequest;
import com.quang.identity_service.dto.request.IntrospecRequest;
import com.quang.identity_service.dto.request.LogoutRequest;
import com.quang.identity_service.dto.response.AuthenticationResponse;
import com.quang.identity_service.dto.response.IntrospecReponse;
import com.quang.identity_service.service.AuthenticationService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class AuthenticationController {
    AuthenticationService authenticationService;

    @PostMapping("/token")
    ApiResponse<AuthenticationResponse> authenticated(@RequestBody AuthenticationRequest authenticationRequest) {
        var result = authenticationService.authenticate(authenticationRequest);
        return ApiResponse.<AuthenticationResponse>builder()
                .code(1000).result(result).build();
    }

    @PostMapping("/introspect")
    ApiResponse<IntrospecReponse> verifitoken(@RequestBody IntrospecRequest introspecRequest)
            throws ParseException, JOSEException {
        var result = authenticationService.introspec(introspecRequest);
        return ApiResponse.<IntrospecReponse>builder().result(result).build();
    }

    @PostMapping("/logout")
    ApiResponse<Void> logouttoken(@RequestBody LogoutRequest logoutRequest) throws ParseException, JOSEException {
        authenticationService.logout(logoutRequest);
        return ApiResponse.<Void>builder().code(1000).build();
    }
    @PostMapping("/refreshtoken")
    ApiResponse<AuthenticationResponse> refreshtoken(@RequestBody RefreshTokenRequest refreshTokenRequest) throws ParseException, JOSEException {
        var result = authenticationService.refreshToken(refreshTokenRequest);
        return ApiResponse.<AuthenticationResponse>builder().result(result).build();
    }
}
