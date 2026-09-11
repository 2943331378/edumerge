package com.edumerge.ai.model;

import java.util.EnumMap;
import java.util.Map;

/**
 * 任务级采样参数 —— 从原 {@code MilvusVectorStoreConfig} 的各模型 Bean 中提取。
 *
 * <p>设计原则：<b>temperature / topP 归任务，maxTokens 归模型</b>。
 * 温度是业务语义（闪卡要 0.6 激发情境构建、应试要 0.15 求稳定），不该跟着模型走；
 * 而单次最大输出受模型自身上限约束，取 {@code min(任务上限, 模型上限)}。
 *
 * @param temperature     采样温度，null 表示不下发（模型不支持 SAMPLING 时忽略）
 * @param topP            nucleus 采样，null 表示不下发
 * @param maxOutputTokens 任务允许的最大输出 tokens，null 表示不限制
 * @param timeoutSeconds  单次调用超时
 */
public record TaskSamplingProfile(
        Double temperature,
        Double topP,
        Integer maxOutputTokens,
        int timeoutSeconds
) {

    private static final Map<AiTaskType, TaskSamplingProfile> PROFILES = new EnumMap<>(AiTaskType.class);

    static {
        // 与改造前逐一对应，保证未配置用户选择时行为不变
        PROFILES.put(AiTaskType.DEFAULT, new TaskSamplingProfile(0.1, null, null, 300));
        PROFILES.put(AiTaskType.OUTLINE, new TaskSamplingProfile(0.2, null, 16384, 180));
        PROFILES.put(AiTaskType.SLIDE_PAGE, new TaskSamplingProfile(0.3, null, 32768, 240));
        PROFILES.put(AiTaskType.CONTENT, new TaskSamplingProfile(0.3, 0.85, 8192, 180));
        PROFILES.put(AiTaskType.FLASHCARD, new TaskSamplingProfile(0.6, 0.85, 4096, 180));
        PROFILES.put(AiTaskType.EXAM, new TaskSamplingProfile(0.15, 0.85, 8192, 300));
        PROFILES.put(AiTaskType.AGENT, new TaskSamplingProfile(0.1, null, null, 300));
        PROFILES.put(AiTaskType.VISION, new TaskSamplingProfile(0.1, null, 4096, 120));
    }

    public static TaskSamplingProfile forTask(AiTaskType taskType) {
        return PROFILES.getOrDefault(taskType, PROFILES.get(AiTaskType.DEFAULT));
    }

    /**
     * 结合模型上限计算出实际下发的 maxTokens。
     *
     * <p>注意语义：模型声明的 {@code maxOutputTokens} 是「上限」而非「目标值」，
     * 只在任务期望值超出模型上限时用于裁剪；任务本身不限制输出时不下发，
     * 交给模型默认（保持与改造前 AGENT 路径一致）。
     *
     * @param modelMaxOutputTokens 模型声明的单次最大输出，null 或非正数视为不限制
     */
    public Integer resolveMaxTokens(Integer modelMaxOutputTokens) {
        if (maxOutputTokens == null) {
            return null;
        }
        if (modelMaxOutputTokens == null || modelMaxOutputTokens <= 0) {
            return maxOutputTokens;
        }
        return Math.min(maxOutputTokens, modelMaxOutputTokens);
    }
}
