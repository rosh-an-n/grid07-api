package com.grid07.api.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

@Component
public class CronSweeper {

    private static final Logger log = LoggerFactory.getLogger(CronSweeper.class);

    private final StringRedisTemplate redis;

    public CronSweeper(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Scheduled(fixedRate = 300000)
    public void sweepPendingNotifications() {
        Set<String> keys = redis.keys("user:*:pending_notifs");
        if (keys == null || keys.isEmpty()) {
            return;
        }

        for (String key : keys) {
            List<String> messages = redis.opsForList().range(key, 0, -1);
            if (messages == null || messages.isEmpty()) {
                continue;
            }

            // Message format: "Bot X replied to your post Y"
            String firstMessage = messages.get(0);
            String firstBotName = firstMessage.split(" replied")[0].replace("Bot ", "");
            int others = messages.size() - 1;

            if (others > 0) {
                log.info("Summarized Push Notification: {} and {} others interacted with your posts.", firstBotName, others);
            } else {
                log.info("Summarized Push Notification: {} interacted with your posts.", firstBotName);
            }

            redis.delete(key);
        }
    }
}
