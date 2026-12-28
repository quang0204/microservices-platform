package com.quang.common.security;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

// Helper lấy thông tin người dùng hiện tại trực tiếp từ JWT Keycloak (không phụ thuộc DB của Identity Service)
public final class JwtUserContext {

    private JwtUserContext() {
    }

    public static Jwt requireCurrentJwt() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken jwtAuth) || !auth.isAuthenticated()) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        return jwtAuth.getToken();
    }

    public static String currentSub() {
        Jwt jwt = requireCurrentJwt();
        String sub = jwt.getSubject();
        if (sub == null || sub.isBlank()) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }
        return sub;
    }

    public static String currentUsername() {
        Jwt jwt = requireCurrentJwt();
        String preferredUsername = jwt.getClaimAsString("preferred_username");
        return (preferredUsername != null && !preferredUsername.isBlank()) ? preferredUsername : currentSub();
    }

    public static String currentEmail() {
        return requireCurrentJwt().getClaimAsString("email");
    }

    public static String currentFullName() {
        Jwt jwt = requireCurrentJwt();
        String name = jwt.getClaimAsString("name");
        return (name != null && !name.isBlank()) ? name : currentUsername();
    }

    public static boolean hasRole(String roleName) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || roleName == null) {
            return false;
        }
        String expected = roleName.startsWith("ROLE_") ? roleName : "ROLE_" + roleName;
        return auth.getAuthorities().stream().anyMatch(a -> expected.equals(a.getAuthority()));
    }

    public static boolean isCurrentUserId(String targetUserId) {
        if (targetUserId == null || targetUserId.isBlank()) {
            return false;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            if (targetUserId.equals(jwt.getSubject()) || targetUserId.equals(jwt.getClaimAsString("userId"))) {
                return true;
            }
        }
        return targetUserId.equals(auth.getName());
    }
}
