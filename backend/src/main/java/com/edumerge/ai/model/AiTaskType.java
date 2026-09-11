package com.edumerge.ai.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * AI 任务类型 —— 用户可分别指定模型的功能维度。
 *
 * <p>每个任务类型声明它所需的模型能力，解析模型时据此校验；
 * {@link #DEFAULT} 表示用户全局默认，自身无能力要求，实际校验的是目标任务的能力。
 */
public enum AiTaskType {

    /** 用户全局默认（设置页里选的那个） */
    DEFAULT("全局默认", null),

    /** 大纲生成、讲解稿、学科分类 */
    OUTLINE("内容大纲", AiCapability.CHAT),

    /** 演示文稿正文页 */
    SLIDE_PAGE("演示文稿页面", AiCapability.CHAT),

    /** 笔记 / 测验 / 思维导图 / 学习计划 / 作文批改 / 统计点评 */
    CONTENT("笔记与测验", AiCapability.CHAT),

    /** 闪卡 */
    FLASHCARD("闪卡", AiCapability.CHAT),

    /** 应试模式出题（低温度） */
    EXAM("应试出题", AiCapability.CHAT),

    /** 导师对话（需要工具调用） */
    AGENT("导师对话", AiCapability.TOOLS),

    /** 图片 / 扫描件 OCR（内部任务，不对用户开放） */
    VISION("图片识别", AiCapability.VISION);

    private final String label;

    /** 该任务对模型的硬性能力要求，null 表示无要求 */
    private final AiCapability requiredCapability;

    AiTaskType(String label, AiCapability requiredCapability) {
        this.label = label;
        this.requiredCapability = requiredCapability;
    }

    public String getLabel() {
        return label;
    }

    public Optional<AiCapability> getRequiredCapability() {
        return Optional.ofNullable(requiredCapability);
    }

    /** 宽松解析：非法值返回 DEFAULT，避免历史数据 / 前端传错导致解析链路中断 */
    public static AiTaskType fromCode(String code) {
        if (code == null || code.isBlank()) {
            return DEFAULT;
        }
        try {
            return AiTaskType.valueOf(code.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return DEFAULT;
        }
    }

    /** 对用户开放的、需要展示在选择界面上的任务类型（不含 DEFAULT，不含 VISION） */
    public static AiTaskType[] selectable() {
        return Arrays.stream(values())
                .filter(t -> t != DEFAULT && t != VISION)
                .toArray(AiTaskType[]::new);
    }
}
