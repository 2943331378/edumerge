package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.common.result.ResultCode;
import com.edumerge.dto.CreateUserRequest;
import com.edumerge.dto.ForgotPasswordRequest;
import com.edumerge.dto.LoginRequest;
import com.edumerge.dto.LoginResponse;
import com.edumerge.dto.LogoutRequest;
import com.edumerge.dto.RefreshTokenRequest;
import com.edumerge.dto.ResetPasswordRequest;
import com.edumerge.dto.SendRegisterCodeRequest;
import com.edumerge.dto.ToggleAutoPrepareRequest;
import com.edumerge.dto.UserResponse;
import com.edumerge.entity.User;
import com.edumerge.security.AuthCookieService;
import com.edumerge.security.JwtUtils;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.EmailVerificationService;
import com.edumerge.service.PasswordResetService;
import com.edumerge.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final UserService userService;
    private final JwtUtils jwtUtils;
    private final PasswordResetService passwordResetService;
    private final EmailVerificationService emailVerificationService;
    private final com.edumerge.security.TokenBlacklistService tokenBlacklistService;
    private final AuthCookieService authCookieService;

    public AuthController(UserService userService, JwtUtils jwtUtils,
                          PasswordResetService passwordResetService,
                          EmailVerificationService emailVerificationService,
                          com.edumerge.security.TokenBlacklistService tokenBlacklistService,
                          AuthCookieService authCookieService) {
        this.userService = userService;
        this.jwtUtils = jwtUtils;
        this.passwordResetService = passwordResetService;
        this.emailVerificationService = emailVerificationService;
        this.tokenBlacklistService = tokenBlacklistService;
        this.authCookieService = authCookieService;
    }

    /** 发送注册邮箱验证码 — 邮箱已注册则拒绝 */
    @PostMapping("/send-register-code")
    public Result<Void> sendRegisterCode(@Valid @RequestBody SendRegisterCodeRequest req) {
        emailVerificationService.sendCode(req.getEmail());
        return Result.success("验证码已发送至邮箱", null);
    }

    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody CreateUserRequest req,
                                          HttpServletResponse response) {
        if (userService.isUsernameTaken(req.getUsername())) {
            return Result.fail(ResultCode.USER_ALREADY_EXISTS.getCode(), "用户名已被注册");
        }
        if (userService.isEmailTaken(req.getEmail())) {
            return Result.fail(ResultCode.USER_ALREADY_EXISTS.getCode(), "邮箱已被注册");
        }

        // 邮箱验证码校验（一次性使用，通过后删除）
        emailVerificationService.verifyCode(req.getEmail(), req.getCode());

        User user = userService.register(req.getUsername(), req.getEmail(),
                req.getPassword(), req.getDisplayName());
        return Result.success("注册成功", writeLoginResponse(response, user, true));
    }

    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req,
                                       HttpServletResponse response) {
        User user = userService.login(req.getUsername(), req.getPassword());
        if (user == null) {
            return Result.fail(ResultCode.INVALID_CREDENTIALS.getCode(), "用户名或密码错误");
        }
        boolean remember = !Boolean.FALSE.equals(req.getRememberMe());
        log.info("用户登录成功: id={}, username={}, remember={}", user.getId(), user.getUsername(), remember);
        return Result.success("登录成功", writeLoginResponse(response, user, remember));
    }

    /** 刷新 access token — 用 refresh token 换取新的 access token（同时轮换新 refresh token） */
    @PostMapping("/refresh")
    public Result<LoginResponse> refresh(@RequestBody(required = false) RefreshTokenRequest req,
                                         HttpServletRequest request,
                                         HttpServletResponse response) {
        String refreshToken = req != null ? req.getRefreshToken() : null;
        if (refreshToken == null || refreshToken.isBlank()) {
            refreshToken = authCookieService.readRefreshToken(request);
        }
        if (!jwtUtils.validateToken(refreshToken) || !jwtUtils.isRefreshToken(refreshToken)) {
            authCookieService.clearAuthCookies(response);
            return Result.fail(ResultCode.INVALID_CREDENTIALS.getCode(), "refreshToken 无效或已过期");
        }

        Long userId = jwtUtils.getUserId(refreshToken);
        User user = userService.getById(userId);
        if (user == null) {
            authCookieService.clearAuthCookies(response);
            return Result.fail(ResultCode.USER_NOT_EXIST.getCode(), "用户不存在");
        }

        // 旋转 refresh token：旧 token 拉黑，避免被重复使用
        blacklistUntilExpiry(refreshToken);
        boolean remember = !Boolean.FALSE.equals(jwtUtils.parseToken(refreshToken).get("remember", Boolean.class));
        log.info("Token 刷新成功: userId={}, remember={}", userId, remember);
        return Result.success("Token 刷新成功", writeLoginResponse(response, user, remember));
    }

    /**
     * 登出 — 拉黑当前 access token 与请求体内的 refreshToken（前端随后清理本地凭证）。
     * 在 /auth/** 白名单下，匿名调用等价于无操作，幂等。
     */
    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = org.springframework.http.HttpHeaders.AUTHORIZATION,
                                              required = false) String authHeader,
                               @RequestBody(required = false) LogoutRequest req,
                               HttpServletRequest request,
                               HttpServletResponse response) {
        String accessToken = authHeader != null && authHeader.startsWith("Bearer ")
                ? authHeader.substring(7)
                : authCookieService.readAccessToken(request);
        blacklistUntilExpiry(accessToken);
        String refreshToken = req != null ? req.getRefreshToken() : null;
        if (refreshToken == null || refreshToken.isBlank()) {
            refreshToken = authCookieService.readRefreshToken(request);
        }
        blacklistUntilExpiry(refreshToken);
        authCookieService.clearAuthCookies(response);
        return Result.success("已登出", null);
    }

    /** token 有效则拉黑至其自然过期时间；已过期/非法则无需处理 */
    private void blacklistUntilExpiry(String token) {
        if (token == null || token.isBlank()) return;
        try {
            if (!jwtUtils.validateToken(token)) return;
            long remainingMs = jwtUtils.parseToken(token).getExpiration().getTime()
                    - System.currentTimeMillis();
            tokenBlacklistService.blacklist(token, java.time.Duration.ofMillis(remainingMs));
        } catch (Exception e) {
            log.debug("登出拉黑失败 (忽略): {}", e.getMessage());
        }
    }

    /** 发送密码重置验证码 — 无论邮箱是否注册都返回统一成功（防枚举） */
    @PostMapping("/forgot-password")
    public Result<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest req) {
        passwordResetService.sendCode(req.getEmail());
        return Result.success("如果该邮箱已注册，验证码已发送至邮箱", null);
    }

    /** 校验验证码并重置密码 */
    @PostMapping("/reset-password")
    public Result<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest req) {
        passwordResetService.resetPassword(req.getEmail(), req.getCode(), req.getNewPassword());
        return Result.success("密码重置成功，请使用新密码登录", null);
    }

    private LoginResponse writeLoginResponse(HttpServletResponse response, User user, boolean remember) {
        LoginResponse body = buildLoginResponse(user, remember);
        authCookieService.writeAuthCookies(response, body.getToken(), body.getRefreshToken(),
                jwtUtils.getExpirationMs() / 1000, jwtUtils.getRefreshExpirationMs() / 1000, remember);
        return body;
    }

    private LoginResponse buildLoginResponse(User user, boolean remember) {
        String role = user.getRole() != null ? user.getRole() : "USER";
        return LoginResponse.builder()
                .token(jwtUtils.generateToken(user.getId(), user.getUsername(), role))
                .refreshToken(jwtUtils.generateRefreshToken(user.getId(), user.getUsername(), role, remember))
                .tokenType("Bearer")
                .expiresIn(jwtUtils.getExpirationMs() / 1000)
                .user(toResponse(user))
                .build();
    }

    @GetMapping("/profile")
    public Result<UserResponse> profile() {
        Long userId = SecurityUtils.getCurrentUserId();
        User user = userService.getById(userId);
        if (user == null) {
            return Result.fail(ResultCode.USER_NOT_EXIST.getCode(), "用户不存在");
        }
        return Result.success(toResponse(user));
    }

    @PutMapping("/profile/auto-prepare")
    public Result<UserResponse> toggleAutoPrepare(@RequestBody ToggleAutoPrepareRequest req) {
        Long userId = SecurityUtils.getCurrentUserId();
        User user = userService.getById(userId);
        if (user == null) {
            return Result.fail(ResultCode.USER_NOT_EXIST.getCode(), "用户不存在");
        }
        int value = Boolean.TRUE.equals(req.getEnabled()) ? 1 : 0;
        user.setAutoPrepare(value);
        userService.updateById(user);
        return Result.success(toResponse(user));
    }

    private UserResponse toResponse(User user) {
        return UserResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .displayName(user.getDisplayName())
                .status(user.getStatus())
                .role(user.getRole() != null ? user.getRole() : "USER")
                .autoPrepare(user.getAutoPrepare() != null ? user.getAutoPrepare() : 1)
                .createdAt(user.getCreatedAt())
                .updatedAt(user.getUpdatedAt())
                .build();
    }
}
