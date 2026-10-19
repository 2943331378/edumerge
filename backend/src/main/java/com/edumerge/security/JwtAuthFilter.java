package com.edumerge.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

@Slf4j
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtils jwtUtils;
    private final TokenBlacklistService tokenBlacklistService;
    private final AuthCookieService authCookieService;

    public JwtAuthFilter(JwtUtils jwtUtils, TokenBlacklistService tokenBlacklistService,
                         AuthCookieService authCookieService) {
        this.jwtUtils = jwtUtils;
        this.tokenBlacklistService = tokenBlacklistService;
        this.authCookieService = authCookieService;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String token = extractToken(request);
        // 必须是 access token：refresh token 签名/有效期都合法，只能靠 type claim 区分，
        // 否则 7 天的 refresh token 可直接当通行证用（access 的 2 小时有效期形同虚设）
        if (token != null && jwtUtils.isAccessToken(token)
                && !tokenBlacklistService.isBlacklisted(token)) {
            Long userId = jwtUtils.getUserId(token);
            String username = jwtUtils.parseToken(token).get("username", String.class);
            String role = jwtUtils.parseToken(token).get("role", String.class);
            if (role == null || role.isBlank()) role = "USER";
            AuthUser authUser = new AuthUser(userId, username, role);
            List<SimpleGrantedAuthority> authorities = List.of(
                    new SimpleGrantedAuthority("ROLE_" + role));
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(authUser, null, authorities);
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }
        filterChain.doFilter(request, response);
    }

    /**
     * 凭证来源优先级：Authorization 头 &gt; HttpOnly Cookie。
     *
     * <p>头优先保证旧客户端/移动端行为不变，也避免浏览器自动携带的 Cookie
     * 覆盖调用方显式指定的身份。</p>
     */
    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (StringUtils.hasText(header) && header.startsWith("Bearer ")) {
            return header.substring(7);
        }
        // 浏览器主路径：HttpOnly Cookie（JS 不可读）
        return authCookieService.readAccessToken(request);
    }
}
