package com.edumerge.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JWT 密钥策略测试 —— 锁住「生产不允许静默随机密钥」这条边界。
 * 随机密钥的后果不是启动失败，而是重启后全员掉线 + 多实例 token 互不认可，
 * 属于最难排查的一类线上故障。
 */
class JwtUtilsTest {

    private static final String STRONG_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private MockEnvironment prodEnv() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        return env;
    }

    private MockEnvironment devEnv() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        return env;
    }

    @Test
    void constructor_failsFastWhenProdSecretMissing() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new JwtUtils("", 3_600_000L, 604_800_000L, prodEnv()));
        assertTrue(ex.getMessage().contains("JWT_SECRET"));
    }

    @Test
    void constructor_failsFastWhenSecretTooShort() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new JwtUtils("short-secret", 3_600_000L, 604_800_000L, devEnv()));
        assertTrue(ex.getMessage().contains("32"), "应提示最小长度要求: " + ex.getMessage());
    }

    @Test
    void constructor_allowsRandomKeyInNonProdWithWarningPath() {
        JwtUtils utils = new JwtUtils("", 3_600_000L, 604_800_000L, devEnv());
        String token = utils.generateToken(1L, "testuser", "USER");
        assertTrue(utils.validateToken(token));
    }

    @Test
    void tokensRoundTripWithConfiguredSecret() {
        JwtUtils utils = new JwtUtils(STRONG_SECRET, 3_600_000L, 604_800_000L, prodEnv());

        String access = utils.generateToken(7L, "alice", "ADMIN");
        assertTrue(utils.validateToken(access));
        assertEquals(7L, utils.getUserId(access));
        assertFalse(utils.isRefreshToken(access));

        String refresh = utils.generateRefreshToken(7L, "alice", "ADMIN");
        assertTrue(utils.isRefreshToken(refresh));
    }

    @Test
    void tokenTypeIsDistinguishable() {
        // refresh token 与 access token 签名相同、都能通过验签，
        // 只有 type claim 能区分 —— 鉴权过滤器必须依赖它，否则 7 天凭证可当 2 小时凭证用
        JwtUtils utils = new JwtUtils(STRONG_SECRET, 3_600_000L, 604_800_000L, prodEnv());

        String access = utils.generateToken(1L, "alice", "USER");
        String refresh = utils.generateRefreshToken(1L, "alice", "USER");

        assertTrue(utils.validateToken(refresh), "refresh token 验签本身是合法的");
        assertTrue(utils.isAccessToken(access));
        assertFalse(utils.isAccessToken(refresh), "refresh token 不得被当作 access token");
        assertFalse(utils.isRefreshToken(access));
        assertTrue(utils.isRefreshToken(refresh));
    }

    @Test
    void validateToken_rejectsTamperedToken() {
        JwtUtils utils = new JwtUtils(STRONG_SECRET, 3_600_000L, 604_800_000L, prodEnv());
        String token = utils.generateToken(1L, "bob", "USER");
        String tampered = token.substring(0, token.length() - 3) + "abc";

        assertFalse(utils.validateToken(tampered));
    }
}
