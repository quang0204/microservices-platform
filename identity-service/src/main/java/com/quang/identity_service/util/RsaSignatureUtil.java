package com.quang.identity_service.util;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

public final class RsaSignatureUtil {

    private static final String ALGORITHM = "SHA256withRSA";
    private static final int MIN_KEY_BITS = 2048;

    private RsaSignatureUtil() {}

    public static String computeSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data != null ? data : new byte[0]);
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    public static String buildPayload(String method, String pathWithQuery,
                                      String timestamp, String nonce, String contentSha256) {
        return method.toUpperCase() + "\n"
                + pathWithQuery + "\n"
                + timestamp + "\n"
                + nonce + "\n"
                + contentSha256;
    }

    public static String buildResponsePayload(int status, String requestNonce,
                                              String timestamp, String respContentSha256) {
        return status + "\n"
                + requestNonce + "\n"
                + timestamp + "\n"
                + respContentSha256;
    }

    public static PrivateKey loadPrivateKey(String pem) throws Exception {
        String base64 = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        return KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }

    public static PublicKey loadPublicKey(String pem) throws Exception {
        String base64 = pem
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        PublicKey key = KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
        if (key instanceof RSAPublicKey rsa && rsa.getModulus().bitLength() < MIN_KEY_BITS) {
            throw new IllegalArgumentException("RSA key must be >= " + MIN_KEY_BITS + " bits");
        }
        return key;
    }

    public static String sign(String data, PrivateKey privateKey) throws Exception {
        Signature s = Signature.getInstance(ALGORITHM);
        s.initSign(privateKey);
        s.update(data.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(s.sign());
    }

    public static boolean verify(String data, String signatureBase64, PublicKey publicKey) {
        try {
            Signature s = Signature.getInstance(ALGORITHM);
            s.initVerify(publicKey);
            s.update(data.getBytes(StandardCharsets.UTF_8));
            return s.verify(Base64.getDecoder().decode(signatureBase64));
        } catch (Exception e) {
            return false;
        }
    }
}
