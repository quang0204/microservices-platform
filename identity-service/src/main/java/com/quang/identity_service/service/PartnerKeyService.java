package com.quang.identity_service.service;

import com.quang.identity_service.entity.ClientKey;
import com.quang.identity_service.reponsitory.ClientKeyRepository;
import com.quang.identity_service.util.RsaSignatureUtil;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
@ConfigurationProperties(prefix = "partner.security")
public class PartnerKeyService {

    private final ClientKeyRepository clientKeyRepository;

    @Setter
    private String serverPrivateKeyPath;

    @Getter
    @Setter
    private List<PartnerKeyConfig> partners = new ArrayList<>();

    private PrivateKey serverPrivateKey;
    private final Map<String, PublicKey> fallbackPublicKeys = new ConcurrentHashMap<>();

    @Getter
    @Setter
    public static class PartnerKeyConfig {
        private String clientId;
        private String keyId;
        private String publicKeyPath;
    }

    @PostConstruct
    public void init() {
        try {
            if (serverPrivateKeyPath == null || serverPrivateKeyPath.isBlank()) {
                throw new IllegalStateException("partner.security.server-private-key-path must be configured");
            }
            Path serverKeyFile = resolveKeyPath(serverPrivateKeyPath);
            this.serverPrivateKey = RsaSignatureUtil.loadPrivateKey(Files.readString(serverKeyFile));
            log.info("Partner Security: Server Private Key loaded from {}", serverKeyFile);

            for (PartnerKeyConfig cfg : partners) {
                Path partnerKeyFile = resolveKeyPath(cfg.getPublicKeyPath());
                PublicKey pk = RsaSignatureUtil.loadPublicKey(Files.readString(partnerKeyFile));
                String keyMap = cfg.getClientId() + ":" + cfg.getKeyId();
                fallbackPublicKeys.put(keyMap, pk);
                log.info("Partner Security: Fallback Public Key loaded for {} from {}", keyMap, partnerKeyFile);
            }
        } catch (Exception e) {
            log.error("Failed to initialize partner cryptographic keys", e);
            throw new IllegalStateException("Partner crypto init failed", e);
        }
    }

    public PrivateKey getServerPrivateKey() {
        return serverPrivateKey;
    }

    public Optional<PublicKey> getPartnerPublicKey(String clientId, String keyId) {
        Optional<ClientKey> dbKey = clientKeyRepository.findByClientIdAndKeyIdAndActiveTrue(clientId, keyId);
        if (dbKey.isPresent()) {
            ClientKey key = dbKey.get();
            if (key.getExpiredAt() != null && !key.getExpiredAt().isAfter(LocalDateTime.now())) {
                log.warn("Partner key expired in DB: {}:{}", clientId, keyId);
                return Optional.empty();
            }
            try {
                return Optional.of(RsaSignatureUtil.loadPublicKey(key.getPublicKey()));
            } catch (Exception e) {
                log.error("Invalid public key stored in DB for {}:{}", clientId, keyId, e);
                return Optional.empty();
            }
        }
        return Optional.ofNullable(fallbackPublicKeys.get(clientId + ":" + keyId));
    }

    private Path resolveKeyPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new IllegalStateException("Key path must not be blank");
        }
        Path direct = Path.of(rawPath);
        if (Files.exists(direct)) {
            return direct;
        }
        // Fallback when running inside identity-service/ while keys/ lives at repo root
        Path parentRelative = Path.of("..").resolve(rawPath);
        if (Files.exists(parentRelative)) {
            return parentRelative;
        }
        throw new IllegalStateException("Key file not found: " + rawPath);
    }
}
