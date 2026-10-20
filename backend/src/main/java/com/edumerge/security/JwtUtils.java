package com.edumerge.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发与校验。
 *
 * <p><b>密钥策略</b>：prod 环境下 {@code app.jwt.secret} 为空直接拒绝启动。
 * 历史实现会静默生成随机密钥——后果是「能启动、能登录，但重启后全员掉线、
 * 多实例之间 token 互不认可」，而日志里只有一行 info，是典型的
 * 「把配置错误伪装成正常运行」。开发环境保留随机密钥（重启掉登录可接受）但打 WARN。
 */
@Slf4j
@Component
public class JwtUtils {

    /** HS256 要求 ≥256 bit；低于此长度 jjwt 会在启动时抛 WeakKeyException（信息不友好） */
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final long expirationMs;
    private final long refreshExpirationMs;

    public JwtUtils(@Value("${app.jwt.secret:}") String secret,
                    @Value("${app.jwt.expiration-ms:604800000}") long expirationMs,
                    @Value("${app.jwt.refresh-expiration-ms:604800000}") long refreshExpirationMs,
                    Environment environment) {
        this.expirationMs = expirationMs;
        this.refreshExpirationMs = refreshExpirationMs;

        if (secret == null || secret.isBlank()) {
            if (environment.matchesProfiles("prod")) {
                throw new IllegalStateException(
                        "生产环境必须通过 JWT_SECRET 注入签名密钥（当前为空）："
                                + "随机密钥会导致重启后全员掉线、多实例 token 互不认可。");
            }
            this.key = Jwts.SIG.HS256.key().build();
            log.warn("未配置 app.jwt.secret，已生成随机密钥（重启后所有 token 失效）。仅可用于本地开发，生产必须注入 JWT_SECRET。");
            return;
        }

        byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "app.jwt.secret 长度不足：HS256 要求至少 " + MIN_SECRET_BYTES + " 字节（当前 "
                            + secretBytes.length + " 字节）。请用 `openssl rand -base64 48` 生成后注入。");
        }
        this.key = Keys.hmacShaKeyFor(secretBytes);
    }

    /** 生成 access token (默认 7d) */
    public String generateToken(Long userId, String username) {
        return generateToken(userId, username, "USER");
    }

    public String generateToken(Long userId, String username, String role) {
        Date now = new Date();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("role", role != null ? role : "USER")
                .claim("type", "access")
                .issuedAt(now)
                .expiration(new Date(now.getTime() + expirationMs))
                .signWith(key)
                .compact();
    }

    /** 生成 refresh token (长期, 默认 7 天) */
    public String generateRefreshToken(Long userId, String username) {
        return generateRefreshToken(userId, username, "USER");
    }

    public String generateRefreshToken(Long userId, String username, String role) {
        return generateRefreshToken(userId, username, role, true);
    }

    /** remember=false 时 refresh token 只用于 session cookie，不改变 token 本身有效期。 */
    public String generateRefreshToken(Long userId, String username, String role, boolean remember) {
        Date now = new Date();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("role", role != null ? role : "USER")
                .claim("type", "refresh")
                .claim("remember", remember)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + refreshExpirationMs))
                .signWith(key)
                .compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long getUserId(String token) {
        return Long.parseLong(parseToken(token).getSubject());
    }

    public boolean validateToken(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 验证 token 类型是否匹配 */
    public boolean isRefreshToken(String token) {
        try {
            Claims claims = parseToken(token);
            return "refresh".equals(claims.get("type", String.class));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 是否为 access token。
     *
     * <p>必须有此判断：refresh token（7 天）与 access token（2 小时）签名相同、都能通过
     * {@link #validateToken}，若不区分类型，refresh token 可直接当通行证使用 ——
     * 到期时间与轮换语义全部失效。
     *
     * <p>不带 {@code type} claim 的早期 token 一律视为非 access（需要重新登录一次），
     * 宁可让老用户重登，也不接受来历不明的凭证类型。
     */
    public boolean isAccessToken(String token) {
        try {
            Claims claims = parseToken(token);
            return "access".equals(claims.get("type", String.class));
        } catch (Exception e) {
            return false;
        }
    }

    public long getExpirationMs() { return expirationMs; }
    public long getRefreshExpirationMs() { return refreshExpirationMs; }
}
