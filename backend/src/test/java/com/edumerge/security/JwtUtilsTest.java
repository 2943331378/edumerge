package com.edumerge.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JWT 凭证类型回归测试（热修）。
 *
 * <p>refresh token 与 access token 签名相同、都能通过验签，只有 {@code type} claim
 * 能区分。鉴权过滤器若不校验类型，7 天的 refresh token 可直接当通行证使用。
 */
class JwtUtilsTest {

    private static final String STRONG_SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private JwtUtils newUtils() {
        return new JwtUtils(STRONG_SECRET, 3_600_000L, 604_800_000L);
    }

    @Test
    void accessTokenIsRecognized() {
        JwtUtils utils = newUtils();
        String access = utils.generateToken(1L, "alice", "USER");

        assertTrue(utils.validateToken(access));
        assertTrue(utils.isAccessToken(access));
        assertFalse(utils.isRefreshToken(access));
    }

    @Test
    void refreshTokenIsNotAnAccessToken() {
        JwtUtils utils = newUtils();
        String refresh = utils.generateRefreshToken(1L, "alice", "ADMIN");

        assertTrue(utils.validateToken(refresh), "refresh token 验签本身是合法的");
        assertFalse(utils.isAccessToken(refresh), "refresh token 不得被当作 access token");
        assertTrue(utils.isRefreshToken(refresh));
    }

    @Test
    void tamperedTokenIsRejected() {
        JwtUtils utils = newUtils();
        String access = utils.generateToken(1L, "alice", "USER");

        assertFalse(utils.isAccessToken(access.substring(0, access.length() - 3) + "abc"));
    }
}
