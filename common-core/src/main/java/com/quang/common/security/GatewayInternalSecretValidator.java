package com.quang.common.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class GatewayInternalSecretValidator {

    private GatewayInternalSecretValidator() {
    }

    public static boolean isValid(String expectedSecret, String incomingSecret) {
        if (expectedSecret == null || expectedSecret.isBlank() || incomingSecret == null) {
            return false;
        }
        return MessageDigest.isEqual(
                incomingSecret.getBytes(StandardCharsets.UTF_8),
                expectedSecret.getBytes(StandardCharsets.UTF_8)
        );
    }
}
