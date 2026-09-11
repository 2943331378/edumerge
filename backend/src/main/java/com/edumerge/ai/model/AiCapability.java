package com.edumerge.ai.model;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 模型能力标签 —— 描述一个模型能干什么。
 *
 * <p>用于把「任务类型」和「模型」做匹配校验：例如导师对话需要 {@link #TOOLS}，
 * 图片识别需要 {@link #VISION}。服务端必须据此二次校验，不能只靠前端过滤下拉框。
 */
public enum AiCapability {

    /** 基础对话能力，所有对话模型都应具备 */
    CHAT,

    /** 工具调用（function calling），导师对话 Agent 依赖 */
    TOOLS,

    /** 图像输入，图片 / 扫描件 OCR 依赖 */
    VISION,

    /** 支持 temperature / topP 等采样参数；reasoner 类模型通常不支持 */
    SAMPLING;

    /** 解析逗号分隔的能力串，非法值直接忽略（配置容错，不因写错一个词导致启动失败） */
    public static Set<AiCapability> parse(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> {
                    try {
                        return AiCapability.valueOf(s.toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException ignored) {
                        return null;
                    }
                })
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** 序列化为逗号分隔串，保持声明顺序 */
    public static String join(Set<AiCapability> caps) {
        if (caps == null || caps.isEmpty()) {
            return "";
        }
        return caps.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    /** 从任意集合解析，用于 yml 的 List&lt;String&gt; 形式 */
    public static Set<AiCapability> parseAll(Iterable<String> values) {
        if (values == null) {
            return Set.of();
        }
        Set<AiCapability> result = new LinkedHashSet<>();
        for (String v : values) {
            result.addAll(parse(v));
        }
        return Collections.unmodifiableSet(result);
    }
}
