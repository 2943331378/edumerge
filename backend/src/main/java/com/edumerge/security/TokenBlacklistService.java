package com.edumerge.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;

/**
 * JWT 登出黑名单 — 登出后到 token 自然过期前的吊销窗口。
 * key = jwt:blacklist:{sha256(token)}，TTL 与 token 剩余有效期一致，过期自动清理、不占内存。
 * Redis 不可用时放行（fail-open）：access token 已缩短至 2h，黑名单失效的暴露窗口有限。
 */
@Slf4j
@Service
public class TokenBlacklistService {

    private static final String KEY_PREFIX = "jwt:blacklist:";

    private final StringRedisTemplate redis;

    public TokenBlacklistService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 拉黑 token 到其自然过期时间（剩余时间非正则无需写入） */
    public void blacklist(String token, Duration remainingTtl) {
        if (token == null || token.isBlank()
                || remainingTtl == null || remainingTtl.isNegative() || remainingTtl.isZero()) {
            return;
        }
        try {
            redis.opsForValue().set(KEY_PREFIX + sha256(token), "1", remainingTtl);
        } catch (Exception e) {
            log.warn("黑名单写入失败 (忽略): {}", e.getMessage());
        }
    }

    public boolean isBlacklisted(String token) {
        if (token == null || token.isBlank()) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey(KEY_PREFIX + sha256(token)));
        } catch (Exception e) {
            // fail-open: Redis 故障时不因此拦截请求
            log.debug("黑名单查询失败 (放行): {}", e.getMessage());
            return false;
        }
    }

    private String sha256(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            // SHA-256 算法必然存在；兜底用原文（key 变长但功能不受影响）
            return token;
        }
    }
}
