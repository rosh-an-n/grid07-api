package com.grid07.api.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final StringRedisTemplate redis;

    public NotificationService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void handle(Long userId, String botName, Long postId) {
        String cooldownKey = "notif:cooldown:user_" + userId;
        String pendingKey = "user:" + userId + ":pending_notifs";
        String message = "Bot " + botName + " replied to your post " + postId;

        if (Boolean.TRUE.equals(redis.hasKey(cooldownKey))) {
            redis.opsForList().rightPush(pendingKey, message);
        } else {
            log.info("Push Notification Sent to User {}", userId);
            redis.opsForValue().set(cooldownKey, "1", Duration.ofMinutes(15));
        }
    }
}
