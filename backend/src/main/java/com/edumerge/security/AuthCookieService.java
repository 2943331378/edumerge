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
 * <p>Access/Refresh token 同时写入 HttpOnly Cookie，前端 JavaScript 不接触 token，
 * 因此 XSS 拿不到凭证（原先 token 存 localStorage，任意 XSS 即可窃取 7 天的 refresh token）。
 * {@code Authorization: Bearer} 仍然保留且优先级更高，用于兼容现有前端与移动端。</p>
 *
 * <p>安全属性：{@code HttpOnly}（JS 不可读）、{@code SameSite=Lax}（拦掉跨站 POST 的 CSRF）、
 * {@code Secure}（生产走 HTTPS，见 {@code app.auth.cookie-secure}）。</p>
 */
@Service
public class AuthCookieService {

    public static final String ACCESS_COOKIE = "edumerge_token";
    public static final String REFRESH_COOKIE = "edumerge_refresh";

    private final boolean secure;

    public AuthCookieService(@Value("${app.auth.cookie-secure:true}") boolean secure) {
        this.secure = secure;
    }

    /** 登录/注册/刷新成功：写入 access + refresh，Max-Age 与 token 有效期一致。 */
    public void writeAuthCookies(HttpServletResponse response, String accessToken, String refreshToken,
                                 long accessMaxAgeSeconds, long refreshMaxAgeSeconds) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(ACCESS_COOKIE, accessToken, accessMaxAgeSeconds).toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(REFRESH_COOKIE, refreshToken, refreshMaxAgeSeconds).toString());
    }

    /** 登出/凭证失效：无论 token 是否有效都清掉浏览器 Cookie。 */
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

    private ResponseCookie cookie(String name, String value, long maxAgeSeconds) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Lax")
                .path("/")
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
    }
}
