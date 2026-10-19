package com.edumerge.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 认证 Cookie 的唯一写入口。
 *
 * <p>Access/Refresh token 只通过 HttpOnly Cookie 下发，前端 JavaScript 不接触 token；
 * Authorization: Bearer 仍保留以兼容旧客户端与移动端。</p>
 */
@Service
public class AuthCookieService {

    public static final String ACCESS_COOKIE = "edumerge_token";
    public static final String REFRESH_COOKIE = "edumerge_refresh";

    private final boolean secure;

    public AuthCookieService(@Value("${app.auth.cookie-secure:false}") boolean secure) {
        this.secure = secure;
    }

    /** 登录/刷新成功：写入 access + refresh（remember=false 时使用 session cookie）。 */
    public void writeAuthCookies(HttpServletResponse response, String accessToken, String refreshToken,
                                 long accessMaxAgeSeconds, long refreshMaxAgeSeconds, boolean remember) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(ACCESS_COOKIE, accessToken, remember ? accessMaxAgeSeconds : null).toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(REFRESH_COOKIE, refreshToken, remember ? refreshMaxAgeSeconds : null).toString());
    }

    /** 登出：无论 token 是否有效都清掉浏览器 Cookie。 */
    public void clearAuthCookies(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(ACCESS_COOKIE, "", 0L).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(REFRESH_COOKIE, "", 0L).toString());
    }

    public String readAccessToken(HttpServletRequest request) {
        return readCookie(request, ACCESS_COOKIE);
    }

    public String readRefreshToken(HttpServletRequest request) {
        return readCookie(request, REFRESH_COOKIE);
    }

    private String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private ResponseCookie cookie(String name, String value, Long maxAgeSeconds) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/");
        if (maxAgeSeconds != null) {
            builder.maxAge(Duration.ofSeconds(maxAgeSeconds));
        }
        return builder.build();
    }
}
