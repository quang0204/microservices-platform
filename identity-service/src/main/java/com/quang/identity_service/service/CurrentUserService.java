package com.quang.identity_service.service;

import com.quang.common.exception.Appexception;
import com.quang.common.exception.ErrorCode;
import com.quang.identity_service.entity.User;
import com.quang.identity_service.reponsitory.UserReponsitory;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class CurrentUserService {

    UserReponsitory userReponsitory;
    PlatformTransactionManager transactionManager;

    // Lấy user hiện tại theo sub (keycloak_id), tự link user cũ hoặc tạo mới nếu chưa có trong MySQL
    public User getOrProvisionCurrentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new Appexception(ErrorCode.UNAUTHENTICATED);
        }

        if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
            return userReponsitory.findByName(authentication.getName())
                    .orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        }

        Jwt jwt = jwtAuth.getToken();
        String sub = jwt.getSubject();
        String preferredUsername = jwt.getClaimAsString("preferred_username");
        String lookupName = (preferredUsername != null && !preferredUsername.isBlank())
                ? preferredUsername
                : sub;

        if (sub == null || sub.isBlank()) {
            return userReponsitory.findByName(lookupName)
                    .orElseThrow(() -> new Appexception(ErrorCode.USER_NOT_EXIT));
        }

        var existingBySub = userReponsitory.findByKeycloakId(sub);
        if (existingBySub.isPresent()) {
            return existingBySub.get();
        }

        try {
            // Tách transaction REQUIRES_NEW để tránh làm rollback transaction cha khi trùng insert lần đầu
            TransactionTemplate requiresNewTx = new TransactionTemplate(transactionManager);
            requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            return requiresNewTx.execute(status -> linkOrCreateUser(sub, lookupName, jwt));
        } catch (DataIntegrityViolationException ex) {
            return userReponsitory.findByKeycloakId(sub)
                    .or(() -> userReponsitory.findByName(lookupName))
                    .orElseThrow(() -> ex);
        }
    }

    public boolean isSameUser(User user) {
        if (user == null) {
            return false;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            String sub = jwtAuth.getToken().getSubject();
            if (sub != null && sub.equals(user.getKeycloakId())) {
                return true;
            }
        }
        return user.getName() != null && user.getName().equals(authentication.getName());
    }

    public boolean isCurrentUserId(String targetUserId) {
        if (targetUserId == null || targetUserId.isBlank()) {
            return false;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth
                && targetUserId.equals(jwtAuth.getToken().getSubject())) {
            return true;
        }
        return userReponsitory.findById(targetUserId)
                .map(this::isSameUser)
                .orElse(false);
    }

    public boolean hasRole(String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || role == null) {
            return false;
        }
        String expected = role.startsWith("ROLE_") ? role : "ROLE_" + role;
        return authentication.getAuthorities().stream()
                .anyMatch(a -> expected.equals(a.getAuthority()));
    }

    private User linkOrCreateUser(String sub, String lookupName, Jwt jwt) {
        var existingBySub = userReponsitory.findByKeycloakId(sub);
        if (existingBySub.isPresent()) {
            return existingBySub.get();
        }

        var existingByName = userReponsitory.findByName(lookupName);
        if (existingByName.isPresent()) {
            User legacyUser = existingByName.get();
            legacyUser.setKeycloakId(sub);
            log.info("[JIT Sync] Linked existing user '{}' with keycloak sub={}", lookupName, sub);
            return userReponsitory.saveAndFlush(legacyUser);
        }

        User newUser = new User();
        newUser.setKeycloakId(sub);
        newUser.setName(lookupName);
        newUser.setFirstName(jwt.getClaimAsString("given_name"));
        newUser.setLastName(jwt.getClaimAsString("family_name"));
        User saved = userReponsitory.saveAndFlush(newUser);
        log.info("[JIT Sync] Provisioned new user '{}' with keycloak sub={}", lookupName, sub);
        return saved;
    }
}
