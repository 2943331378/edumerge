package com.edumerge.service;

import com.edumerge.common.exception.BusinessException;
import com.edumerge.common.result.ResultCode;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.mail.internet.MimeMessage;

/**
 * 邮件发送服务 — 验证码邮件统一出口
 *
 * - 异步发送（asyncExecutor），最多等待 5s，超时返回成功（邮件可能仍在投递）
 * - SMTP 未配置时打印验证码到控制台（本地开发回退）
 */
@Slf4j
@Service
public class MailSenderService {

    private final JavaMailSender mailSender;
    private final ExecutorService asyncExecutor;

    @Value("${app.mail.from:}")
    private String mailFrom;

    @Value("${app.mail.from-name:EduMerge}")
    private String mailFromName;

    @Value("${spring.mail.username:}")
    private String mailUsername;

    @Value("${spring.mail.password:}")
    private String mailPassword;

    public MailSenderService(JavaMailSender mailSender,
                             @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.mailSender = mailSender;
        this.asyncExecutor = asyncExecutor;
    }

    /** 异步发送验证码邮件；SMTP 未配置时打印验证码到控制台（本地开发回退） */
    public void sendVerificationCode(String to, String code) {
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
                helper.setSubject("【EduMerge】邮箱验证码");
                helper.setText("您的邮箱验证码是：" + code + "，5 分钟内有效。"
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

    /** 日志脱敏: t***@example.com */
    private String masked(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return email;
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
