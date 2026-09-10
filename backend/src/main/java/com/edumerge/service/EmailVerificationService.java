package com.edumerge.service;

import com.edumerge.common.exception.BusinessException;
import com.edumerge.common.result.ResultCode;
import com.edumerge.config.RedisConfig;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 注册邮箱验证码服务 — 注册时验证邮箱真实性
 *
 * 与 PasswordResetService 对称：Redis `reg_code:` 前缀、TTL 300s、最多 5 次验证尝试。
 * 发送前校验邮箱未被注册；验证通过后删除验证码，保证一次注册一个邮箱。
 */
@Slf4j
@Service
public class EmailVerificationService {

    private static final String CODE_KEY_PREFIX = "reg_code:";
    private static final String ATTEMPTS_KEY_PREFIX = "reg_attempts:";

    private final RedisConfig.RedisCache redisCache;
    private final UserService userService;
    private final MailSenderService mailSenderService;

    @Value("${app.mail.code-ttl-seconds:300}")
    private long codeTtlSeconds;

    @Value("${app.mail.code-max-attempts:5}")
    private int codeMaxAttempts;

    public EmailVerificationService(RedisConfig.RedisCache redisCache,
                                    UserService userService,
                                    MailSenderService mailSenderService) {
        this.redisCache = redisCache;
        this.userService = userService;
        this.mailSenderService = mailSenderService;
    }

    /** 发送注册验证码 — 邮箱已被注册（或被他人用作用户名）则拒绝，与 register 的检查一致 */
    public void sendCode(String email) {
        String normalized = normalize(email);
        if (userService.isEmailTaken(normalized)) {
            throw new BusinessException(ResultCode.USER_ALREADY_EXISTS.getCode(), "邮箱已被注册");
        }
        String code = generateCode();
        redisCache.set(CODE_KEY_PREFIX + normalized, sha256(code), codeTtlSeconds, TimeUnit.SECONDS);
        redisCache.set(ATTEMPTS_KEY_PREFIX + normalized, "0", codeTtlSeconds, TimeUnit.SECONDS);
        mailSenderService.sendVerificationCode(normalized, code);
    }

    /** 校验注册验证码；通过后删除，验证码一次性使用 */
    public void verifyCode(String email, String code) {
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

        redisCache.delete(codeKey);
        redisCache.delete(attemptsKey);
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
}
