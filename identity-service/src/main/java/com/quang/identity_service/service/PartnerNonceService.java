package com.quang.identity_service.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
@RequiredArgsConstructor
public class PartnerNonceService {

    private final StringRedisTemplate redis;

    public boolean markUsed(String clientId, String nonce, Duration ttl) {
        Boolean ok = redis.opsForValue()
                .setIfAbsent("sig:nonce:" + clientId + ":" + nonce, "1", ttl);
        return Boolean.TRUE.equals(ok);
    }
}
