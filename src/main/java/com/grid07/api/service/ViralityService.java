package com.grid07.api.service;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class ViralityService {

    private final StringRedisTemplate redis;

    public ViralityService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void addPoints(Long postId, int points) {
        redis.opsForValue().increment("post:" + postId + ":virality_score", points);
    }

    // Returns true if the bot slot was acquired, false if the cap was already reached.
    public boolean incrementBotCount(Long postId) {
        String key = "post:" + postId + ":bot_count";
        Long count = redis.opsForValue().increment(key);
        if (count != null && count > 100) {
            redis.opsForValue().decrement(key);
            return false;
        }
        return true;
    }

    public void decrementBotCount(Long postId) {
        redis.opsForValue().decrement("post:" + postId + ":bot_count");
    }

    // Returns true if the cooldown key was freshly set (request is allowed).
    // Returns false if the key already existed (cooldown is active, request blocked).
    public boolean checkAndSetCooldown(Long botId, Long humanId) {
        String key = "cooldown:bot_" + botId + ":human_" + humanId;
        Boolean set = redis.opsForValue().setIfAbsent(key, "1", Duration.ofMinutes(10));
        return Boolean.TRUE.equals(set);
    }
}
