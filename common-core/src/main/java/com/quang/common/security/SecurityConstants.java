package com.quang.common.security;

// Hằng số dùng chung giữa Gateway, Identity Service và Business Service để đọc chung Redis & Header
public final class SecurityConstants {
    public static final String HEADER_INTERNAL_SECRET = "X-Internal-Secret";
    public static final String REVOKED_BEFORE_KEY_PREFIX = "auth:revoked_before:";
    public static final String REVOKED_JTI_KEY_PREFIX = "auth:revoked_jti:";
    public static final String CUSTOMER_STATUS_KEY_PREFIX = "auth:customer_status:";

    public static final String STATUS_BANNED = "BANNED";
    public static final String STATUS_SUSPENDED = "SUSPENDED";
    public static final String STATUS_PENDING_KEYCLOAK_DISABLE = "PENDING_KEYCLOAK_DISABLE";

    private SecurityConstants() {
    }

    public static boolean isBlockedStatus(String status) {
        return STATUS_BANNED.equals(status)
                || STATUS_SUSPENDED.equals(status)
                || STATUS_PENDING_KEYCLOAK_DISABLE.equals(status);
    }
}
