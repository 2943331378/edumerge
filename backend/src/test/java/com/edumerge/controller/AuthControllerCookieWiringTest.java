package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.LoginRequest;
import com.edumerge.dto.LoginResponse;
import com.edumerge.entity.User;
import com.edumerge.security.AuthCookieService;
import com.edumerge.security.JwtUtils;
import com.edumerge.security.TokenBlacklistService;
import com.edumerge.service.EmailVerificationService;
import com.edumerge.service.PasswordResetService;
import com.edumerge.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 认证 Cookie 的<b>接线</b>测试 —— 直接调用控制器方法，验证 token 真的被写进 Set-Cookie。
 *
 * <p>{@link com.edumerge.security.AuthCookieServiceTest} 只证明 Cookie 格式正确，
 * 证明不了"登录/刷新/登出是否真的调用了它"。这里补的就是这层：漏调用的后果是
 * 用户以为已登出、但 Cookie 还在浏览器里继续有效。</p>
 */
class AuthControllerCookieWiringTest {

    private final UserService userService = mock(UserService.class);
    private final JwtUtils jwtUtils = mock(JwtUtils.class);
    private final TokenBlacklistService tokenBlacklistService = mock(TokenBlacklistService.class);
    private final AuthCookieService authCookieService = new AuthCookieService(false);

    private AuthController controller;
    private User user;

    @BeforeEach
    void setUp() {
        controller = new AuthController(userService, jwtUtils, mock(PasswordResetService.class),
                mock(EmailVerificationService.class), tokenBlacklistService, authCookieService);

        user = User.builder().id(7L).username("cookieuser").email("c@example.test").role("USER").build();

        when(jwtUtils.generateToken(anyLong(), anyString(), anyString())).thenReturn("access-token");
        when(jwtUtils.generateRefreshToken(anyLong(), anyString(), anyString())).thenReturn("refresh-token");
        when(jwtUtils.getExpirationMs()).thenReturn(7200000L);
        when(jwtUtils.getRefreshExpirationMs()).thenReturn(604800000L);
    }

    @Test
    void login_writesHttpOnlyCookiesAndStillReturnsTokensInBody() {
        when(userService.login("cookieuser", "pw")).thenReturn(user);
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<LoginResponse> result = controller.login(
                LoginRequest.builder().username("cookieuser").password("pw").build(), response);

        assertThat(result.getCode()).isZero();
        // 响应体保持兼容：现有前端仍从 JSON 取 token
        assertThat(result.getData().getToken()).isEqualTo("access-token");
        assertThat(result.getData().getRefreshToken()).isEqualTo("refresh-token");

        List<String> cookies = response.getHeaders("Set-Cookie");
        assertThat(cookies).hasSize(2);
        assertThat(cookies.get(0)).contains("edumerge_token=access-token").contains("HttpOnly");
        assertThat(cookies.get(1)).contains("edumerge_refresh=refresh-token").contains("HttpOnly");
    }

    @Test
    void login_withBadCredentials_writesNoCookies() {
        when(userService.login(anyString(), anyString())).thenReturn(null);
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<LoginResponse> result = controller.login(
                LoginRequest.builder().username("x").password("y").build(), response);

        assertThat(result.getCode()).isNotZero();
        assertThat(response.getHeaders("Set-Cookie")).isEmpty();
    }

    @Test
    void refresh_readsTokenFromCookieWhenBodyIsAbsent() {
        when(jwtUtils.validateToken("refresh-token")).thenReturn(true);
        when(jwtUtils.isRefreshToken("refresh-token")).thenReturn(true);
        when(jwtUtils.getUserId("refresh-token")).thenReturn(7L);
        when(userService.getById(7L)).thenReturn(user);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthCookieService.REFRESH_COOKIE, "refresh-token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<LoginResponse> result = controller.refresh(null, request, response);

        assertThat(result.getCode()).isZero();
        assertThat(response.getHeaders("Set-Cookie"))
                .hasSize(2)
                .allSatisfy(cookie -> assertThat(cookie).contains("HttpOnly"));
    }

    @Test
    void refresh_withInvalidToken_clearsCookies() {
        when(jwtUtils.validateToken(anyString())).thenReturn(false);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthCookieService.REFRESH_COOKIE, "stale"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<LoginResponse> result = controller.refresh(null, request, response);

        assertThat(result.getCode()).isNotZero();
        assertThat(response.getHeaders("Set-Cookie"))
                .hasSize(2)
                .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
    }

    @Test
    void logout_blacklistsCookieTokensAndClearsCookies() {
        when(jwtUtils.validateToken(anyString())).thenReturn(false); // 走黑名单 no-op 分支，只验接线
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(AuthCookieService.ACCESS_COOKIE, "access-token"),
                new Cookie(AuthCookieService.REFRESH_COOKIE, "refresh-token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        Result<Void> result = controller.logout(null, null, request, response);

        assertThat(result.getCode()).isZero();
        assertThat(response.getHeaders("Set-Cookie"))
                .hasSize(2)
                .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
        verify(jwtUtils).validateToken("access-token");
        verify(jwtUtils).validateToken("refresh-token");
    }

    @Test
    void register_writesCookiesToo() {
        when(userService.isUsernameTaken(anyString())).thenReturn(false);
        when(userService.isEmailTaken(anyString())).thenReturn(false);
        when(userService.register(anyString(), anyString(), anyString(), any())).thenReturn(user);
        MockHttpServletResponse response = new MockHttpServletResponse();

        var req = new com.edumerge.dto.CreateUserRequest();
        req.setUsername("cookieuser");
        req.setEmail("c@example.test");
        req.setPassword("pw123456");
        req.setCode("123456");

        Result<LoginResponse> result = controller.register(req, response);

        assertThat(result.getCode()).isZero();
        assertThat(response.getHeaders("Set-Cookie")).hasSize(2);
    }
}
