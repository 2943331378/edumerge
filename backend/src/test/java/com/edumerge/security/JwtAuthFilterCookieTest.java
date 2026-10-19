package com.edumerge.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link JwtAuthFilter} 的凭证来源契约。
 *
 * <p>Cookie 是新增的可信来源，因此必须显式钉住三件事：
 * 没有 Authorization 头时 Cookie 能通过认证、头与 Cookie 并存时头优先、
 * Cookie 里塞 refresh token 不能当通行证（type claim 校验不能被新路径绕过）。</p>
 */
class JwtAuthFilterCookieTest {

    private JwtUtils jwtUtils;
    private TokenBlacklistService tokenBlacklistService;
    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        jwtUtils = new JwtUtils("test-secret-0123456789abcdef0123456789abcdef", 7200000L, 604800000L,
                new MockEnvironment());
        tokenBlacklistService = mock(TokenBlacklistService.class);
        when(tokenBlacklistService.isBlacklisted(anyString())).thenReturn(false);
        filter = new JwtAuthFilter(jwtUtils, tokenBlacklistService, new AuthCookieService(false));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void accessTokenInCookie_authenticatesWithoutAuthorizationHeader() throws Exception {
        String token = jwtUtils.generateToken(42L, "cookieuser", "USER");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/documents");
        request.setCookies(new Cookie(AuthCookieService.ACCESS_COOKIE, token));

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(((AuthUser) auth.getPrincipal()).getUserId()).isEqualTo(42L);
        assertThat(((AuthUser) auth.getPrincipal()).getUsername()).isEqualTo("cookieuser");
    }

    @Test
    void authorizationHeaderWinsOverCookie() throws Exception {
        String headerToken = jwtUtils.generateToken(1L, "fromheader", "USER");
        String cookieToken = jwtUtils.generateToken(2L, "fromcookie", "USER");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/documents");
        request.addHeader("Authorization", "Bearer " + headerToken);
        request.setCookies(new Cookie(AuthCookieService.ACCESS_COOKIE, cookieToken));

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(((AuthUser) auth.getPrincipal()).getUserId()).isEqualTo(1L);
        assertThat(((AuthUser) auth.getPrincipal()).getUsername()).isEqualTo("fromheader");
    }

    @Test
    void refreshTokenInCookie_isRejected() throws Exception {
        String refreshToken = jwtUtils.generateRefreshToken(7L, "someone", "USER");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/documents");
        request.setCookies(new Cookie(AuthCookieService.ACCESS_COOKIE, refreshToken));

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void blacklistedCookieToken_isRejected() throws Exception {
        String token = jwtUtils.generateToken(9L, "revoked", "USER");
        when(tokenBlacklistService.isBlacklisted(token)).thenReturn(true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/documents");
        request.setCookies(new Cookie(AuthCookieService.ACCESS_COOKIE, token));

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
