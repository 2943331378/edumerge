package com.edumerge.common.exception;

/**
 * 永久性处理失败 —— 重试不可能成功，例如模型未开通、鉴权失败、文件本身不可解析。
 *
 * <p><b>MQ 消费者遇到本异常必须停止自动重试</b>：落库 FAILED + 投死信 + ack，
 * 而不是让消息在重投里反复触发同样的无效工作。
 *
 * <p>2026-11-11 事故：视觉模型 {@code qwen-vl-max} 在现网 key 下恒定 404，
 * 但错误被当成可重试，同一份 86 页扫描件被逐页调用、随进程 OOM 被重投 10 次，
 * 每次都把内存推到容器限额，最终形成 14 分钟的重启风暴。
 */
public class NonRetryableProcessingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NonRetryableProcessingException(String message) {
        super(message);
    }

    public NonRetryableProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}
