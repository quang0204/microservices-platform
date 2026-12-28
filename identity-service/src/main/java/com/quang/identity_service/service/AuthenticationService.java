package com.quang.identity_service.service;

import java.text.ParseException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.StringJoiner;
import java.util.UUID;

import com.quang.identity_service.dto.TokenPair;
import com.quang.identity_service.dto.request.RefreshTokenRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.quang.identity_service.dto.request.AuthenticationRequest;
import com.quang.identity_service.dto.request.IntrospecRequest;
import com.quang.identity_service.dto.request.LogoutRequest;
import com.quang.identity_service.dto.response.AuthenticationResponse;
import com.quang.identity_service.dto.response.IntrospecReponse;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.exception.Appexception;
import com.quang.identity_service.exception.ErrorCode;
import com.quang.identity_service.reponsitory.UserReponsitory;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class AuthenticationService {
    UserReponsitory userReponsitory;
    TokenStoreService tokenStoreService;
    TokenBlacklistService tokenBlacklistService;

    @NonFinal
    @Value("${jwt.Signed_key}")
    protected String signedKey;
    @NonFinal
    @Value("${jwt.valid-duration}")
    protected long validDuration;

    @NonFinal
    @Value("${jwt.refreshable-duration}")
    protected long refreshableDuration;

    public AuthenticationResponse authenticate(AuthenticationRequest authenticationRequest) {
        var user = userReponsitory
                .findByName(authenticationRequest.getName())
                .orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(10);

        boolean authenticated = passwordEncoder.matches(authenticationRequest.getPassword(), user.getPassword());
        if (!authenticated) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
      AuthenticationResponse response = generateAndStoreTokenPair(user);
        log.info("Authentication response : {}", response);
        return response;
    }

    private String genarateToken(User user,long validDuration) {
        JWSHeader jwsHeader = new JWSHeader(JWSAlgorithm.HS512);
        JWTClaimsSet jwtClaimsSet = new JWTClaimsSet.Builder()
                .subject(user.getName())
                .issuer("Quang.com")
                .issueTime(new Date())
                .expirationTime(new Date(Instant.now().plus(validDuration, ChronoUnit.SECONDS).toEpochMilli()))
                .jwtID(UUID.randomUUID().toString())
                .claim("Scope", buildScope(user))
                .claim("userId", user.getId())
                .build();
        Payload payload = new Payload(jwtClaimsSet.toJSONObject());
        JWSObject jwsObject = new JWSObject(jwsHeader, payload);
        try {
            jwsObject.sign(new MACSigner(signedKey.getBytes()));
            return jwsObject.serialize();
        } catch (JOSEException e) {
            log.error("Cannot create token", e);
            throw new RuntimeException(e);
        }
    }
    public AuthenticationResponse refreshToken(RefreshTokenRequest refreshTokenRequest) throws ParseException, JOSEException {
        var signedJWT = verifyToken(refreshTokenRequest.getRefreshtoken());
        String username = signedJWT.getJWTClaimsSet().getSubject();
        TokenPair tokenPair = tokenStoreService.getTokenPair(username);
        if(tokenPair == null || !tokenPair.getRefreshToken().equals(refreshTokenRequest.getRefreshtoken())) {
            throw  new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        User user = userReponsitory.findByName(username)
                .orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        AuthenticationResponse reponse = generateAndStoreTokenPair(user);
        log.info("Authentication response : {}", reponse);
        return reponse;
    }
    private AuthenticationResponse generateAndStoreTokenPair(User user){
        String accessToken = genarateToken(user,validDuration);
        String refreshToken = genarateToken(user,refreshableDuration);
        log.info("Create succes accessToken : {}", accessToken );
        log.info("Create succes refreshToken : {}", refreshToken );
        try{
            Date refeshtokenexpritime = SignedJWT.parse(refreshToken).getJWTClaimsSet().getExpirationTime();
            tokenStoreService.saveToken(user.getName(),accessToken,refreshToken,refeshtokenexpritime);

        }catch(ParseException e){
            log.error("Error parsing refresh token", e);
            throw new RuntimeException(e);
        }
        return AuthenticationResponse.builder()
                .accesstoken(accessToken)
                .refreshToken(refreshToken)
                .authenticated(true)
                .build();
    }
    public IntrospecReponse introspec(IntrospecRequest introspecRequest) throws JOSEException, ParseException {
        boolean validate = true;
        try {
            verifyToken(introspecRequest.getAccesstoken());
        } catch (Appexception e) {
            validate = false;
        }
        return IntrospecReponse.builder().valid(validate).build();
    }

    public void logout(LogoutRequest logoutRequest) throws ParseException, JOSEException {
        var sigtoken = verifyToken(logoutRequest.getAccesstoken());
        String username = sigtoken.getJWTClaimsSet().getSubject();
        TokenPair tokenPair = tokenStoreService.getTokenPair(username);
        if(tokenPair != null ) {
            Date refeshexpiry = SignedJWT.parse(tokenPair.getRefreshToken()).getJWTClaimsSet().getExpirationTime();
            tokenBlacklistService.blacklistToken(username,tokenPair,refeshexpiry);
        }
        tokenStoreService.deleteToken(username);
        log.info("User {} logged out — token pair blacklisted, session removed", username);
    }

    private SignedJWT verifyToken(String token) throws JOSEException, ParseException {
        JWSVerifier jwsVerifier = new MACVerifier(signedKey.getBytes());
        SignedJWT signedJWT = SignedJWT.parse(token);
        Date expriTime = signedJWT.getJWTClaimsSet().getExpirationTime();
        var verifier = signedJWT.verify(jwsVerifier);
        if (!(verifier && expriTime.after(new Date()))) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        if (tokenBlacklistService.isTokenBlacklisted(signedJWT.getJWTClaimsSet().getSubject(),token)) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        return signedJWT;
    }

    private String buildScope(User user) {
        StringJoiner scope = new StringJoiner(" ");

        if (!CollectionUtils.isEmpty(user.getRoles())) {
            user.getRoles().forEach(role -> {
                scope.add("ROLE_" + role.getName());

                if (!CollectionUtils.isEmpty(role.getPermissions())) {
                    role.getPermissions().forEach(permission -> scope.add(permission.getName()));
                }
            });
        }

        return scope.toString();
    }
}
