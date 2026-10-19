package com.edumerge.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AuthCookieServiceTest {

    @Test
    void writesHttpOnlySameSiteCookiesWithRememberMaxAge() {
        AuthCookieService service = new AuthCookieService(true);
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeAuthCookies(response, "access", "refresh", 7200, 604800, true);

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
    void rememberFalseUsesSessionCookies() {
        AuthCookieService service = new AuthCookieService(false);
        MockHttpServletResponse response = new MockHttpServletResponse();

        service.writeAuthCookies(response, "access", "refresh", 7200, 604800, false);

        assertThat(response.getHeaders("Set-Cookie"))
                .allSatisfy(cookie -> assertThat(cookie).doesNotContain("Max-Age"))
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
                .allSatisfy(cookie -> assertThat(cookie).contains("Max-Age=0"));
    }
}
