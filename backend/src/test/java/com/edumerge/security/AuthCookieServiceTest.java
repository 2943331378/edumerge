package com.edumerge.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HttpOnly Cookie 认证的契约测试。
 *
 * <p>三个属性一个都不能少：{@code HttpOnly} 决定 XSS 能否读到 token，
 * {@code SameSite=Lax} 决定跨站 POST 能否带上凭证，{@code Secure} 决定明文 HTTP 下会不会泄露。</p>
 */
class AuthCookieServiceTest {

    @Test
    void writesHttpOnlySameSiteCookiesWithTokenLifetime() {
        AuthCookieService service = new AuthCookieService(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeAuthCookies(response, "access", "refresh", 7200, 604800);

        List<String> cookies = response.getHeaders("Set-Cookie");
        assertThat(cookies).hasSize(2);
        assertThat(cookies.get(0))
                .contains("edumerge_token=access")
                .contains("HttpOnly")
                .contains("Secure")
                .contains("SameSite=Lax")
                .contains("Max-Age=7200");
        assertThat(cookies.get(1))
                .contains("edumerge_refresh=refresh")
                .contains("Max-Age=604800");
    }

    @Test
    void secureFlagFollowsConfiguration() {
        MockHttpServletResponse response = new MockHttpServletResponse();

        new AuthCookieService(false).writeAuthCookies(response, "a", "r", 7200, 604800);

        assertThat(response.getHeaders("Set-Cookie"))
                .allSatisfy(cookie -> assertThat(cookie).doesNotContain("Secure"));
    }

    @Test
    void readsCookiesAndClearsThemOnLogout() {
        AuthCookieService service = new AuthCookieService(false);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(
                new Cookie(AuthCookieService.ACCESS_COOKIE, "access"),
                new Cookie(AuthCookieService.REFRESH_COOKIE, "refresh"));

        assertThat(service.readAccessToken(request)).isEqualTo("access");
        assertThat(service.readRefreshToken(request)).isEqualTo("refresh");

        MockHttpServletResponse response = new MockHttpServletResponse();
        service.clearAuthCookies(response);
        assertThat(response.getHeaders("Set-Cookie"))
                .hasSize(2)
                .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
    }

    @Test
    void missingOrBlankCookieReadsAsNull() {
        AuthCookieService service = new AuthCookieService(false);
        MockHttpServletRequest noCookies = new MockHttpServletRequest();
        assertThat(service.readAccessToken(noCookies)).isNull();

        MockHttpServletRequest blank = new MockHttpServletRequest();
        blank.setCookies(new Cookie(AuthCookieService.ACCESS_COOKIE, "  "));
        assertThat(service.readAccessToken(blank)).isNull();
    }
}
