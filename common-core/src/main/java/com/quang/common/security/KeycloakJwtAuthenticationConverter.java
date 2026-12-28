package com.quang.common.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

// Chuyển đổi JWT của Keycloak (realm_access.roles + preferred_username) sang Spring Security Authentication
public final class KeycloakJwtAuthenticationConverter {

    private KeycloakJwtAuthenticationConverter() {
    }

    public static Converter<Jwt, AbstractAuthenticationToken> toConverter() {
        return jwt -> {
            List<GrantedAuthority> authorities = new ArrayList<>();

            Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
            if (realmAccess != null && realmAccess.get("roles") instanceof Collection<?> roles) {
                for (Object role : roles) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
                }
            }

            String legacyScope = jwt.getClaimAsString("Scope");
            if (legacyScope != null && !legacyScope.isBlank()) {
                for (String scopeToken : legacyScope.trim().split("\\s+")) {
                    authorities.add(new SimpleGrantedAuthority(scopeToken));
                }
            }

            String principalName = jwt.getClaimAsString("preferred_username");
            if (principalName == null || principalName.isBlank()) {
                principalName = jwt.getSubject();
            }
            return new JwtAuthenticationToken(jwt, authorities, principalName);
        };
    }
}
