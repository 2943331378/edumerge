package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.common.result.ResultCode;
import com.edumerge.dto.CreateUserRequest;
import com.edumerge.dto.ForgotPasswordRequest;
import com.edumerge.dto.LoginRequest;
import com.edumerge.dto.LoginResponse;
import com.edumerge.dto.ResetPasswordRequest;
import com.edumerge.dto.SendRegisterCodeRequest;
import com.edumerge.dto.UserResponse;
import com.edumerge.entity.User;
import com.edumerge.security.JwtUtils;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.EmailVerificationService;
import com.edumerge.service.PasswordResetService;
import com.edumerge.service.UserService;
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

    public AuthController(UserService userService, JwtUtils jwtUtils,
                          PasswordResetService passwordResetService,
                          EmailVerificationService emailVerificationService) {
        this.userService = userService;
        this.jwtUtils = jwtUtils;
        this.passwordResetService = passwordResetService;
        this.emailVerificationService = emailVerificationService;
    }

    /** 发送注册邮箱验证码 — 邮箱已注册则拒绝 */
    @PostMapping("/send-register-code")
    public Result<Void> sendRegisterCode(@Valid @RequestBody SendRegisterCodeRequest req) {
        emailVerificationService.sendCode(req.getEmail());
        return Result.success("验证码已发送至邮箱", null);
    }

    @PostMapping("/register")
    public Result<LoginResponse> register(@Valid @RequestBody CreateUserRequest req) {
        if (userService.existsByUsername(req.getUsername())) {
            return Result.fail(ResultCode.USER_ALREADY_EXISTS.getCode(), "用户名已被注册");
        }
        if (userService.existsByEmail(req.getEmail())) {
            return Result.fail(ResultCode.USER_ALREADY_EXISTS.getCode(), "邮箱已被注册");
        }

        // 邮箱验证码校验（一次性使用，通过后删除）
        emailVerificationService.verifyCode(req.getEmail(), req.getCode());

        User user = userService.register(req.getUsername(), req.getEmail(),
                req.getPassword(), req.getDisplayName());
        return Result.success("注册成功", buildLoginResponse(user));
    }

    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        User user = userService.login(req.getUsername(), req.getPassword());
        if (user == null) {
            return Result.fail(ResultCode.INVALID_CREDENTIALS.getCode(), "用户名或密码错误");
        }
        log.info("用户登录成功: id={}, username={}", user.getId(), user.getUsername());
        return Result.success("登录成功", buildLoginResponse(user));
    }

    /** 刷新 access token — 用 refresh token 换取新的 access token */
    // TODO: 替换 Map<String, String> 为 RefreshTokenRequest DTO（仅含 refreshToken 字段）
    @PostMapping("/refresh")
    public Result<LoginResponse> refresh(@RequestBody java.util.Map<String, String> body) {
        String refreshToken = body.get("refreshToken");
        if (refreshToken == null || refreshToken.isBlank()) {
            return Result.fail(ResultCode.INVALID_CREDENTIALS.getCode(), "缺少 refreshToken");
        }
        if (!jwtUtils.validateToken(refreshToken) || !jwtUtils.isRefreshToken(refreshToken)) {
            return Result.fail(ResultCode.INVALID_CREDENTIALS.getCode(), "refreshToken 无效或已过期");
        }

        Long userId = jwtUtils.getUserId(refreshToken);
        User user = userService.getById(userId);
        if (user == null) {
            return Result.fail(ResultCode.USER_NOT_EXIST.getCode(), "用户不存在");
        }

        log.info("Token 刷新成功: userId={}", userId);
        return Result.success("Token 刷新成功", buildLoginResponse(user));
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

    private LoginResponse buildLoginResponse(User user) {
        String role = user.getRole() != null ? user.getRole() : "USER";
        return LoginResponse.builder()
                .token(jwtUtils.generateToken(user.getId(), user.getUsername(), role))
                .refreshToken(jwtUtils.generateRefreshToken(user.getId(), user.getUsername(), role))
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
    public Result<UserResponse> toggleAutoPrepare(@RequestBody java.util.Map<String, Object> body) {
        Long userId = SecurityUtils.getCurrentUserId();
        User user = userService.getById(userId);
        if (user == null) {
            return Result.fail(ResultCode.USER_NOT_EXIST.getCode(), "用户不存在");
        }
        Object enabled = body.get("enabled");
        int value = (enabled instanceof Boolean && (Boolean) enabled) ? 1 : 0;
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
