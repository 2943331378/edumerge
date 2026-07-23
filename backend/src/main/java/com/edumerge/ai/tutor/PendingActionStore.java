package com.edumerge.ai.tutor;

import com.edumerge.config.RedisConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class PendingActionStore {

    private final RedisConfig.RedisCache redisCache;
    private final ObjectMapper objectMapper;
    private static final String PREFIX = "tutor:pending:";

    @Value("${app.tutor.confirm.ttl-seconds:300}")
    private long ttlSeconds;

    public PendingActionStore(RedisConfig.RedisCache redisCache, ObjectMapper objectMapper) {
        this.redisCache = redisCache;
        this.objectMapper = objectMapper;
    }

    public void store(String actionId, PendingAction action) {
        try {
            redisCache.set(PREFIX + actionId, action, ttlSeconds, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("PendingAction 存储失败: {}", e.getMessage());
        }
    }

    public PendingAction consume(String actionId) {
        try {
            Object obj = redisCache.get(PREFIX + actionId);
            if (obj == null) return null;
            redisCache.delete(PREFIX + actionId);
            return objectMapper.convertValue(obj, PendingAction.class);
        } catch (Exception e) {
            log.warn("PendingAction 读取失败: {}", e.getMessage());
            return null;
        }
    }

    public record PendingAction(
            String toolName,
            Map<String, Object> args,
            Long userId,
            Long docId,
            String docUuid,
            String sessionId,
            String description
    ) {}
}
