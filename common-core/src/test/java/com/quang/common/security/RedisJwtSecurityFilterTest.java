package com.quang.common.security;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RedisJwtSecurityFilterTest {

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private FilterChain filterChain;

    private RedisJwtSecurityFilter filter;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        filter = RedisJwtSecurityFilter.withRedisOnlyStatusCheck(redis);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsOldAccessTokenOfBannedAccountInBusinessService() throws Exception {
        setJwt("sub-banned", "jti-1", Instant.now().minusSeconds(10));
        when(redis.hasKey(SecurityConstants.REVOKED_JTI_KEY_PREFIX + "jti-1")).thenReturn(false);
        when(valueOps.get(SecurityConstants.REVOKED_BEFORE_KEY_PREFIX + "sub-banned")).thenReturn(null);
        when(valueOps.get(SecurityConstants.CUSTOMER_STATUS_KEY_PREFIX + "sub-banned")).thenReturn("BANNED");

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilterInternal(new MockHttpServletRequest(), response, filterChain);

        assertEquals(403, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    @Test
    void rejectsPendingKeycloakDisableFailClosed() throws Exception {
        setJwt("sub-pending", "jti-2", Instant.now().minusSeconds(10));
        when(redis.hasKey(SecurityConstants.REVOKED_JTI_KEY_PREFIX + "jti-2")).thenReturn(false);
        when(valueOps.get(SecurityConstants.REVOKED_BEFORE_KEY_PREFIX + "sub-pending")).thenReturn(null);
        when(valueOps.get(SecurityConstants.CUSTOMER_STATUS_KEY_PREFIX + "sub-pending"))
                .thenReturn(SecurityConstants.STATUS_PENDING_KEYCLOAK_DISABLE);

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilterInternal(new MockHttpServletRequest(), response, filterChain);

        assertEquals(403, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    @Test
    void checksRevokedBeforeIndependentlyOfActiveCustomerStatus() throws Exception {
        Instant tokenIat = Instant.now().minusSeconds(60);
        setJwt("sub-active", "jti-3", tokenIat);
        when(redis.hasKey(SecurityConstants.REVOKED_JTI_KEY_PREFIX + "jti-3")).thenReturn(false);
        when(valueOps.get(SecurityConstants.REVOKED_BEFORE_KEY_PREFIX + "sub-active"))
                .thenReturn(String.valueOf(Instant.now().getEpochSecond()));

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilterInternal(new MockHttpServletRequest(), response, filterChain);

        assertEquals(401, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    @Test
    void failsClosedWhenRedisIsUnreachable() throws Exception {
        setJwt("sub-any", "jti-4", Instant.now().minusSeconds(10));
        when(redis.hasKey(anyString())).thenThrow(new RedisConnectionFailureException("Redis down"));

        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilterInternal(new MockHttpServletRequest(), response, filterChain);

        assertEquals(401, response.getStatus());
        verifyNoInteractions(filterChain);
    }

    private void setJwt(String sub, String jti, Instant issuedAt) {
        Jwt jwt = Jwt.withTokenValue("mock-jwt")
                .header("alg", "RS256")
                .subject(sub)
                .jti(jti)
                .issuedAt(issuedAt)
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(), sub));
    }
}
