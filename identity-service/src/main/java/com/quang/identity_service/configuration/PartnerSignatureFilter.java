package com.quang.identity_service.configuration;

import com.quang.identity_service.service.PartnerKeyService;
import com.quang.identity_service.service.PartnerNonceService;
import com.quang.identity_service.util.RsaSignatureUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

@Slf4j
@Component
@RequiredArgsConstructor
public class PartnerSignatureFilter extends OncePerRequestFilter {

    private static final long MAX_SKEW_MS = 5 * 60 * 1000;
    private static final Duration NONCE_TTL = Duration.ofMinutes(15);
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final Pattern NONCE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{16,64}$");

    private final PartnerKeyService partnerKeyService;
    private final PartnerNonceService partnerNonceService;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return path == null || !path.startsWith("/api/partner");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String requestId = request.getHeader("X-Request-ID");
        String clientId = request.getHeader("X-Client-Id");
        String keyId = request.getHeader("X-Key-Id");
        String timestamp = request.getHeader("X-Timestamp");
        String nonce = request.getHeader("X-Nonce");
        String contentSha256 = request.getHeader("X-Content-SHA256");
        String signature = request.getHeader("X-Signature");

        if (clientId == null || keyId == null || timestamp == null
                || nonce == null || contentSha256 == null || signature == null
                || requestId == null || requestId.isBlank()) {
            log.warn("Partner signature rejected: Missing required signature headers");
            writeError(response, HttpStatus.UNAUTHORIZED, "Missing signature headers");
            return;
        }

        if (!NONCE_PATTERN.matcher(nonce).matches()) {
            log.warn("Partner signature rejected: Invalid nonce format");
            writeError(response, HttpStatus.UNAUTHORIZED, "Authentication failed");
            return;
        }

        long ts;
        try {
            ts = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            writeError(response, HttpStatus.UNAUTHORIZED, "Authentication failed");
            return;
        }
        if (Math.abs(System.currentTimeMillis() - ts) > MAX_SKEW_MS) {
            log.warn("Partner signature rejected: Request expired for client [{}]", clientId);
            writeError(response, HttpStatus.UNAUTHORIZED, "Request expired");
            return;
        }

        Optional<PublicKey> partnerPublicKey = partnerKeyService.getPartnerPublicKey(clientId, keyId);
        if (partnerPublicKey.isEmpty()) {
            log.warn("Partner signature rejected: Unknown or expired client/key [{}:{}]", clientId, keyId);
            writeError(response, HttpStatus.UNAUTHORIZED, "Authentication failed");
            return;
        }

        String rawUri = request.getRequestURI();
        String ctxPath = request.getContextPath();
        String pathWithoutContext = (ctxPath != null && !ctxPath.isEmpty() && rawUri.startsWith(ctxPath))
                ? rawUri.substring(ctxPath.length())
                : rawUri;
        String pathWithQuery = pathWithoutContext
                + (request.getQueryString() != null ? "?" + request.getQueryString() : "");

        String canonicalString = RsaSignatureUtil.buildPayload(
                request.getMethod(), pathWithQuery, timestamp, nonce, contentSha256);

        if (!RsaSignatureUtil.verify(canonicalString, signature, partnerPublicKey.get())) {
            log.warn("Partner signature rejected: Invalid RSA signature for client [{}]", clientId);
            writeError(response, HttpStatus.UNAUTHORIZED, "Signature verification failed");
            return;
        }

        byte[] requestBody = readBodyLimited(request);
        if (requestBody == null) {
            log.warn("Partner signature rejected: Body too large for client [{}]", clientId);
            writeError(response, HttpStatus.CONTENT_TOO_LARGE, "Payload too large");
            return;
        }

        String calculatedSha256 = RsaSignatureUtil.computeSha256(requestBody);
        if (!MessageDigest.isEqual(
                calculatedSha256.getBytes(StandardCharsets.UTF_8),
                contentSha256.getBytes(StandardCharsets.UTF_8))) {
            log.warn("TAMPERING DETECTED: client [{}], computed [{}] != header [{}]",
                    clientId, calculatedSha256, contentSha256);
            writeError(response, HttpStatus.BAD_REQUEST, "Payload tampered: Body hash mismatch");
            return;
        }

        if (!partnerNonceService.markUsed(clientId, nonce, NONCE_TTL)) {
            log.warn("REPLAY DETECTED: client [{}], nonce [{}]", clientId, nonce);
            writeError(response, HttpStatus.UNAUTHORIZED, "Replay attack detected: Nonce already used");
            return;
        }

        log.info("PARTNER SECURITY PASSED: Client [{}], Method [{}], Path [{}]",
                clientId, request.getMethod(), pathWithQuery);

        CachedBodyHttpServletRequest wrappedRequest = new CachedBodyHttpServletRequest(request, requestBody);
        ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);

        filterChain.doFilter(wrappedRequest, wrappedResponse);

        signResponse(wrappedResponse, nonce);
        wrappedResponse.copyBodyToResponse();
    }

    private void signResponse(ContentCachingResponseWrapper response, String requestNonce) throws IOException {
        try {
            byte[] respBody = response.getContentAsByteArray();
            int statusCode = response.getStatus();
            String respTs = String.valueOf(System.currentTimeMillis());
            String respSha256 = RsaSignatureUtil.computeSha256(respBody);
            String respCanonical = RsaSignatureUtil.buildResponsePayload(
                    statusCode, requestNonce, respTs, respSha256);
            String respSignature = RsaSignatureUtil.sign(
                    respCanonical, partnerKeyService.getServerPrivateKey());

            response.setHeader("X-Resp-Timestamp", respTs);
            response.setHeader("X-Resp-Content-SHA256", respSha256);
            response.setHeader("X-Resp-Signature", respSignature);
        } catch (Exception e) {
            log.error("Failed to sign partner response", e);
            response.resetBuffer();
            writeError(response, HttpStatus.INTERNAL_SERVER_ERROR, "Response signing failed");
        }
    }

    private byte[] readBodyLimited(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            return null;
        }
        try (InputStream in = request.getInputStream()) {
            byte[] data = in.readNBytes(MAX_BODY_BYTES + 1);
            return data.length > MAX_BODY_BYTES ? null : data;
        }
    }

    private void writeError(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"status\":" + status.value() + ",\"error\":\"" + message + "\"}");
    }

    private static class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
        private final byte[] cachedBody;

        CachedBodyHttpServletRequest(HttpServletRequest request, byte[] cachedBody) {
            super(request);
            this.cachedBody = cachedBody;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(cachedBody);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return bais.read();
                }

                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {}
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
