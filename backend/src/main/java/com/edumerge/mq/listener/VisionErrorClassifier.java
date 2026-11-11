package com.edumerge.mq.listener;

import java.util.List;
import java.util.Locale;

/**
 * 视觉模型错误分类 —— 区分「重试可能成功」与「永久性失败」。
 *
 * <p>永久性失败（模型未开通、无权访问、鉴权失败、余额不足）在下一页调用里也必然失败。
 * 若继续逐页重试，一份 86 页扫描件会打出 86 次无效请求，并把内存推向容器限额；
 * 因此 {@link DocumentTextExtractor} 遇到永久性失败时会立刻中止整个 OCR。
 *
 * <p>判定依据是供应商错误文本（DashScope/OpenAI 兼容端点），不做 HTTP 状态码猜测 ——
 * 异常里通常没有结构化状态码，只有 {@code "code":"model_not_found"} 这类字符串。
 */
public final class VisionErrorClassifier {

    private VisionErrorClassifier() {
    }

    /** 一旦出现即代表「再调也不会好」的错误片段（小写比较） */
    private static final List<String> PERMANENT_MARKERS = List.of(
            "model_not_found",
            "model not exist",
            "does not exist or you do not have access",
            "access denied",
            "invalid_api_key",
            "invalid api key",
            "incorrect api key",
            "unauthorized",
            "insufficient_quota",
            "arrearage",
            "余额不足"
    );

    /**
     * @param errorMessage 供应商返回的错误文本（可能为 null）
     * @return true 表示永久性失败，调用方应中止而不是继续重试
     */
    public static boolean isPermanent(String errorMessage) {
        if (errorMessage == null || errorMessage.isBlank()) {
            return false;
        }
        String normalized = errorMessage.toLowerCase(Locale.ROOT);
        for (String marker : PERMANENT_MARKERS) {
            if (normalized.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
