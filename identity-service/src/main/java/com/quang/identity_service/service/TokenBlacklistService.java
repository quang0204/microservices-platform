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
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenBlacklistService {
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private static final String PREFIX = "blacklist:";

    public void blacklistToken(String username, TokenPair tokenPair, Date refeshExpỉry) {
     try{
         String json = objectMapper.writeValueAsString(tokenPair);
         long ttlMillis = refeshExpỉry.getTime() - System.currentTimeMillis();

         if (ttlMillis > 0) {
             redisTemplate.opsForValue().set(
                     PREFIX + username,
                     json,
                     Duration.ofMillis(ttlMillis)
             );
         }
     }catch(Exception e){
         log.error("Error serializing blacklist pair", e);
         throw new RuntimeException(e);
     }

    }
    public boolean isTokenBlacklisted(String username, String token) {
        String json = redisTemplate.opsForValue().get(PREFIX + username);
        if (json == null) {
            return false;
        }
        try{
            TokenPair tokenPair = objectMapper.readValue(json, TokenPair.class);
            return tokenPair.getAccessToken().equals(token)
                    ||tokenPair.getRefreshToken().equals(token);

        }catch(Exception e){
            log.error("Error serializing blacklist pair", e);
            return false;
        }
    }
}
