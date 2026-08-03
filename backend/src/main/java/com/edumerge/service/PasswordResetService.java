package com.edumerge.service;

import com.edumerge.common.exception.BusinessException;
import com.edumerge.common.result.ResultCode;
import com.edumerge.config.RedisConfig;
import com.edumerge.entity.User;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.mail.internet.MimeMessage;

/**
 * 密码重置验证码服务 — 邮箱验证码找回密码
 *
 * 设计要点：
 * - 防枚举：邮箱不存在/禁用时静默返回，Controller 层统一成功响应
 * - 验证码 SHA-256 存储于 Redis（不存明文），TTL 300s，最多 5 次验证尝试
 * - 邮件异步发送；SMTP 未配置时打印验证码到控制台（本地开发回退）
 */
@Slf4j
@Service
public class PasswordResetService {

    private static final String CODE_KEY_PREFIX = "pw_reset:code:";
    private static final String ATTEMPTS_KEY_PREFIX = "pw_reset:attempts:";

    private final JavaMailSender mailSender;
    private final RedisConfig.RedisCache redisCache;
    private final UserService userService;
    private final ExecutorService asyncExecutor;

    @Value("${app.mail.code-ttl-seconds:300}")
    private long codeTtlSeconds;

    @Value("${app.mail.code-max-attempts:5}")
    private int codeMaxAttempts;

    @Value("${app.mail.from:}")
    private String mailFrom;

    @Value("${app.mail.from-name:EduMerge}")
    private String mailFromName;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    public PasswordResetService(JavaMailSender mailSender,
                                RedisConfig.RedisCache redisCache,
                                UserService userService,
                                @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.mailSender = mailSender;
        this.redisCache = redisCache;
        this.userService = userService;
        this.asyncExecutor = asyncExecutor;
    }

    /** 发送验证码 — 无论邮箱是否注册都返回统一成功（防枚举） */
    public void sendCode(String email) {
        String normalized = normalize(email);
        User user = userService.getByEmail(normalized);
        String code = generateCode();
        redisCache.set(CODE_KEY_PREFIX + normalized, sha256(code), codeTtlSeconds, TimeUnit.SECONDS);
        redisCache.set(ATTEMPTS_KEY_PREFIX + normalized, "0", codeTtlSeconds, TimeUnit.SECONDS);
        if (user == null || (user.getStatus() != null && user.getStatus() == 0)) {
            // 防枚举: 未注册/禁用邮箱也写入假验证码，使 reset-password 的错误响应不可区分
            log.warn("忘记密码: 邮箱不存在或已禁用, 静默处理 email={}", masked(normalized));
            return;
        }
        sendEmailAsync(normalized, code);
    }

    /** 校验验证码并重置密码 */
    public void resetPassword(String email, String code, String newPassword) {
        String normalized = normalize(email);
        String codeKey = CODE_KEY_PREFIX + normalized;
        String attemptsKey = ATTEMPTS_KEY_PREFIX + normalized;

        int attempts = 0;
        Object raw = redisCache.get(attemptsKey);
        if (raw != null) {
            attempts = Integer.parseInt((String) raw);
        }

        // 已锁死 → 清掉整组 key，需重新获取验证码
        if (attempts >= codeMaxAttempts) {
            redisCache.delete(codeKey);
            redisCache.delete(attemptsKey);
            throw new BusinessException(ResultCode.VERIFICATION_CODE_TOO_MANY_ATTEMPTS);
        }

        String storedHash = (String) redisCache.get(codeKey);
        if (storedHash == null) {
            throw new BusinessException(ResultCode.VERIFICATION_CODE_EXPIRED);
        }
        byte[] inputHash = sha256(code).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(storedHash.getBytes(StandardCharsets.UTF_8), inputHash)) {
            attempts++;
            redisCache.set(attemptsKey, String.valueOf(attempts), codeTtlSeconds, TimeUnit.SECONDS);
            if (attempts >= codeMaxAttempts) {
                // 第 5 次失败 → 验证码作废，必须重新获取
                redisCache.delete(codeKey);
                throw new BusinessException(ResultCode.VERIFICATION_CODE_TOO_MANY_ATTEMPTS);
            }
            throw new BusinessException(ResultCode.VERIFICATION_CODE_INVALID);
        }

        // 防枚举: 不存在的邮箱走到这里也返回与验证码错误相同的响应
        User user = userService.getByEmail(normalized);
        if (user == null) {
            throw new BusinessException(ResultCode.VERIFICATION_CODE_INVALID);
        }
        userService.updatePassword(user.getId(), newPassword);
        redisCache.delete(codeKey);
        redisCache.delete(attemptsKey);
        log.info("密码重置成功: userId={}", user.getId());
    }

    /** 异步发送邮件；SMTP 未配置时打印验证码到控制台（本地开发回退） */
    private void sendEmailAsync(String to, String code) {
        if (mailFrom.isBlank() || mailUsername.isBlank() || mailPassword.isBlank()) {
            log.info("[DEV] 邮箱未配置 SMTP — 验证码打印到控制台: to={}, code={}", masked(to), code);
            return;
        }
        CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
            try {
                MimeMessage msg = mailSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(msg, true, "UTF-8");
                helper.setFrom(mailFrom, mailFromName);
                helper.setTo(to);
                helper.setSubject("【EduMerge】密码重置验证码");
                helper.setText("您的密码重置验证码是：" + code + "，5 分钟内有效。"
                        + "若非本人操作，请忽略此邮件。", false);
                mailSender.send(msg);
                log.info("验证码邮件已发送: to={}", masked(to));
            } catch (Exception e) {
                log.error("验证码邮件发送失败: to={}, err={}", masked(to), e.getMessage());
                throw new RuntimeException(e);
            }
        }, asyncExecutor);
        try {
            future.get(5, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new BusinessException(ResultCode.EMAIL_SEND_FAILED);
        } catch (TimeoutException e) {
            log.warn("邮件发送超时(可能仍在投递): to={}", masked(to));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 6 位数字码: 100000-999999，避免前导零歧义 */
    private String generateCode() {
        SecureRandom sr = new SecureRandom();
        return String.valueOf(100000 + sr.nextInt(900000));
    }

    /** SHA-256 hex — Redis 中不存明文验证码 */
    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    private String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    /** 日志脱敏: t***@example.com */
    private String masked(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return email;
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
