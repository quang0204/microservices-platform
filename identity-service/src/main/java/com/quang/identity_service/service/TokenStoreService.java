package com.quang.identity_service.service;

import com.quang.identity_service.dto.TokenPair;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Date;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class TokenStoreService {
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private static final String PREFIX = "session:";
    public void saveToken(String username, String accessToken, String refreshToken, Date refreshExpiry) {
        try {
            TokenPair tokenPair = TokenPair.builder()
                    .accessToken(accessToken)
                    .refreshToken(refreshToken)
                    .build();
            String json = objectMapper.writeValueAsString(tokenPair);
            long ttlMillis = refreshExpiry.getTime() - System.currentTimeMillis();
            if (ttlMillis > 0) {
                redisTemplate.opsForValue().set(PREFIX + username, json, Duration.ofMillis(ttlMillis));
            }

        }catch (Exception  e){
            log.error("Error serializing token pair", e);
            throw new RuntimeException(e);
        }
    }
    public TokenPair getTokenPair(String username) {
        String json =  redisTemplate.opsForValue().get(PREFIX + username);
        if(json == null){
            return null;
        }
        try{
            return objectMapper.readValue(json, TokenPair.class);
        }catch (Exception e){
            log.error("Error parsing token pair", e);
            return null;
        }
    }
    public void deleteToken(String username) {
        redisTemplate.delete(PREFIX + username);
    }
}
