package com.edumerge.ai.model;

import com.edumerge.entity.AiModel;

import java.util.Map;
import java.util.Set;

/**
 * 运行时可用的模型描述 —— 由 {@link AiModelRegistry} 从 {@link AiModel} 解析而来。
 *
 * @param available 该模型当前是否可用（主要是 api_key_env 能否解析到非空 Key）
 */
public record ResolvedModel(
        String modelKey,
        String displayName,
        String subtitle,
        String provider,
        String baseUrl,
        String apiKeyEnv,
        String modelName,
        int maxOutputTokens,
        Set<AiCapability> capabilities,
        Map<String, Object> extraParams,
        Set<AiTaskType> defaultFor,
        String tier,
        boolean internalOnly,
        int sortOrder,
        int configVersion,
        boolean available
) {

    public static ResolvedModel from(AiModel entity, Map<String, Object> extraParams, boolean available) {
        return new ResolvedModel(
                entity.getModelKey(),
                entity.getDisplayName(),
                entity.getSubtitle(),
                entity.getProvider(),
                entity.getBaseUrl(),
                entity.getApiKeyEnv(),
                entity.getModelName(),
                entity.getMaxOutputTokens() != null ? entity.getMaxOutputTokens() : 8192,
                AiCapability.parse(entity.getCapabilities()),
                extraParams != null ? Map.copyOf(extraParams) : Map.of(),
                parseTaskTypes(entity.getDefaultFor()),
                entity.getTier() != null ? entity.getTier() : "BASIC",
                entity.getInternalOnly() != null && entity.getInternalOnly() == 1,
                entity.getSortOrder() != null ? entity.getSortOrder() : 0,
                entity.getConfigVersion() != null ? entity.getConfigVersion() : 1,
                available
        );
    }

    private static Set<AiTaskType> parseTaskTypes(String csv) {
        if (csv == null || csv.isBlank()) {
            return Set.of();
        }
        Set<AiTaskType> result = new java.util.LinkedHashSet<>();
        for (String part : csv.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                result.add(AiTaskType.valueOf(trimmed.toUpperCase(java.util.Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                // 配置里写了不认识的任务类型：忽略即可，不阻断启动
            }
        }
        return java.util.Collections.unmodifiableSet(result);
    }

    public boolean supports(AiCapability capability) {
        return capabilities.contains(capability);
    }

    public boolean isDefaultFor(AiTaskType taskType) {
        return defaultFor.contains(taskType);
    }

    /** 是否具备 SAMPLING 能力（决定是否下发 temperature / topP） */
    public boolean supportsSampling() {
        return capabilities.contains(AiCapability.SAMPLING);
    }

    /** 该模型是否满足某任务的能力要求（任务无要求时恒为 true） */
    public boolean supportsTask(AiTaskType taskType) {
        return taskType.getRequiredCapability().map(this::supports).orElse(true);
    }

    /** 供用户端展示的名称，缺失时回退到 model_key */
    public String label() {
        return displayName != null && !displayName.isBlank() ? displayName : modelKey;
    }
}
