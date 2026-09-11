package com.edumerge.ai.model;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.AiModel;
import com.edumerge.mapper.AiModelMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * AI 模型注册表 —— 模型路由的唯一数据源。
 *
 * <p>启动流程：从 yml 增量补齐缺失条目 → 加载可用模型到内存 → 校验每个任务类型是否有可用模型。
 * <p>同步语义见 {@link #seedMissingModels()}：新增走 yml，修改走数据库。
 * <p>可用性判定：{@code api_key_env} 能否解析到非空值。不做运行时网络探测，零额外请求。
 * <p>设计约定：注册表初始化失败<b>不阻断应用启动</b>，此时所有解析都会走平台默认，功能不中断。
 */
@Slf4j
@Component
public class AiModelRegistry {

    private final AiModelMapper aiModelMapper;
    private final AiModelProperties properties;
    private final Environment environment;
    private final ObjectMapper objectMapper;

    /** 全部启用模型（含不可用），按 sortOrder 排序 */
    private volatile List<ResolvedModel> orderedModels = List.of();

    /** modelKey -> ResolvedModel，仅含启用模型 */
    private volatile Map<String, ResolvedModel> modelsByKey = Map.of();

    /** 用户可选模型：启用 + 可用 + 非 internalOnly */
    private volatile List<ResolvedModel> selectableModels = List.of();

    public AiModelRegistry(AiModelMapper aiModelMapper,
                           AiModelProperties properties,
                           Environment environment,
                           ObjectMapper objectMapper) {
        this.aiModelMapper = aiModelMapper;
        this.properties = properties;
        this.environment = environment;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void init() {
        try {
            seedMissingModels();
            reload();
            validateCoverage();
        } catch (Exception e) {
            log.error("AI 模型注册表初始化失败，将全部退回平台默认模型（功能不中断）: {}", e.getMessage(), e);
        }
    }

    // ===== 初始化 =====

    /**
     * 用 yml 清单补齐数据库中缺失的模型条目。
     *
     * <p>同步语义：<b>新增走 yml，修改走数据库</b>。
     * <ul>
     *   <li>yml 里有、DB 里没有 → 自动插入（运维新增模型零操作，重启即生效）</li>
     *   <li>DB 里已存在 → 一律以数据库为准，<b>不被 yml 覆盖</b>（保留管理端改配置、停用模型的余地）</li>
     * </ul>
     *
     * <p>早期版本是「仅当表为空时全量 seed」，导致改 yml 后线上不生效、必须手动 UPDATE 数据库；
     * 改为增量补齐后，新增条目自动生效，而修改既有条目仍需走数据库（或管理端）。
     */
    private void seedMissingModels() {
        List<AiModelProperties.SeedModel> seeds = properties.getModels();
        if (seeds == null || seeds.isEmpty()) {
            log.warn("app.ai.models 未配置，模型注册表将为空");
            return;
        }

        Set<String> existingKeys = aiModelMapper.selectList(null).stream()
                .map(AiModel::getModelKey)
                .collect(Collectors.toSet());

        int inserted = 0;
        for (AiModelProperties.SeedModel seed : seeds) {
            if (seed.getKey() == null || seed.getKey().isBlank()) {
                continue;
            }
            if (existingKeys.contains(seed.getKey())) {
                continue;
            }
            aiModelMapper.insert(buildEntity(seed));
            inserted++;
        }

        if (inserted > 0) {
            log.info("已从 app.ai.models 补齐 {} 个模型条目（共 {} 条，已存在的以数据库为准）",
                    inserted, seeds.size());
        }
    }

    private AiModel buildEntity(AiModelProperties.SeedModel seed) {
        return AiModel.builder()
                .modelKey(seed.getKey())
                .displayName(seed.getDisplayName() != null ? seed.getDisplayName() : seed.getKey())
                .subtitle(seed.getSubtitle())
                .provider(seed.getProvider() != null ? seed.getProvider() : "DeepSeek")
                .baseUrl(seed.getBaseUrl())
                .apiKeyEnv(seed.getApiKeyEnv())
                .modelName(seed.getModelName() != null ? seed.getModelName() : seed.getKey())
                .maxOutputTokens(seed.getMaxOutputTokens() != null ? seed.getMaxOutputTokens() : 8192)
                .capabilities(seed.getCapabilities() != null && !seed.getCapabilities().isEmpty()
                        ? String.join(",", seed.getCapabilities()) : AiCapability.CHAT.name())
                .extraParamsJson(toJson(seed.getExtraParams()))
                .defaultFor(seed.getDefaultFor() != null && !seed.getDefaultFor().isEmpty()
                        ? String.join(",", seed.getDefaultFor()) : null)
                .tier(seed.getTier() != null ? seed.getTier() : "BASIC")
                .internalOnly(Boolean.TRUE.equals(seed.getInternalOnly()) ? 1 : 0)
                .enabled(1)
                .sortOrder(seed.getSortOrder() != null ? seed.getSortOrder() : 0)
                .configVersion(1)
                .deleted(0)
                .build();
    }

    /** 重新加载内存注册表；管理端变更模型配置后调用 */
    public synchronized void reload() {
        List<AiModel> entities = aiModelMapper.selectList(
                new LambdaQueryWrapper<AiModel>()
                        .eq(AiModel::getEnabled, 1)
                        .orderByAsc(AiModel::getSortOrder)
                        .orderByAsc(AiModel::getId));

        List<ResolvedModel> resolved = new ArrayList<>(entities.size());
        for (AiModel entity : entities) {
            Map<String, Object> extraParams = fromJson(entity.getExtraParamsJson());
            boolean available = resolveApiKey(entity.getApiKeyEnv()) != null;
            ResolvedModel model = ResolvedModel.from(entity, extraParams, available);
            if (!available) {
                log.warn("模型 {} 不可用：环境变量 {} 未配置或为空", model.modelKey(), model.apiKeyEnv());
            }
            resolved.add(model);
        }

        Map<String, ResolvedModel> byKey = new LinkedHashMap<>();
        for (ResolvedModel m : resolved) {
            byKey.put(m.modelKey(), m);
        }

        List<ResolvedModel> selectable = resolved.stream()
                .filter(m -> m.available() && !m.internalOnly())
                .collect(java.util.stream.Collectors.toList());

        this.orderedModels = List.copyOf(resolved);
        this.modelsByKey = Map.copyOf(byKey);
        this.selectableModels = List.copyOf(selectable);

        log.info("AI 模型注册表已加载：启用 {} 个，其中可用 {} 个，用户可选 {} 个",
                resolved.size(), resolved.stream().filter(ResolvedModel::available).count(), selectable.size());
    }

    /**
     * 校验每个任务类型是否有可用模型兜底 —— 用于区分「平台配错」和「用户选错」。
     * 缺失只告警，不阻断启动。
     */
    private void validateCoverage() {
        for (AiTaskType taskType : AiTaskType.values()) {
            if (taskType == AiTaskType.DEFAULT) {
                continue;
            }
            if (findPlatformDefault(taskType).isEmpty() && findFirstAvailable(taskType).isEmpty()) {
                log.error("任务类型 {}（{}）没有任何可用模型，该功能的模型解析将只能依赖代理兜底，请检查 app.ai.models 配置",
                        taskType.name(), taskType.getLabel());
            }
        }
    }

    // ===== 查询 =====

    public boolean isUserSelectionEnabled() {
        return properties.getUserSelection().isEnabled();
    }

    /** 全部启用模型（含不可用），用于管理端展示 */
    public List<ResolvedModel> listAll() {
        return orderedModels;
    }

    /** 用户可选模型（启用 + 可用 + 非内部专用） */
    public List<ResolvedModel> listSelectable() {
        return selectableModels;
    }

    public Optional<ResolvedModel> find(String modelKey) {
        if (modelKey == null || modelKey.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(modelsByKey.get(modelKey));
    }

    /** 平台默认模型：default_for 声明命中该任务、且可用 */
    public Optional<ResolvedModel> findPlatformDefault(AiTaskType taskType) {
        return orderedModels.stream()
                .filter(ResolvedModel::available)
                .filter(m -> m.isDefaultFor(taskType))
                .findFirst();
    }

    /** 兜底模型：该任务能力要求下第一个可用模型 */
    public Optional<ResolvedModel> findFirstAvailable(AiTaskType taskType) {
        return orderedModels.stream()
                .filter(ResolvedModel::available)
                .filter(m -> supportsTask(m, taskType))
                .min(Comparator.comparingInt(ResolvedModel::sortOrder));
    }

    /** 模型是否满足任务的能力要求（判定逻辑由 ResolvedModel 承载） */
    public boolean supportsTask(ResolvedModel model, AiTaskType taskType) {
        return model.supportsTask(taskType);
    }

    // ===== 内部工具 =====

    /**
     * 解析 API Key。{@code apiKeyEnv} 支持逗号分隔的多个候选变量名，按顺序取第一个非空值 ——
     * 用于兼容同一厂商在不同部署里的不同变量命名（例如通义既可配 DASHSCOPE_API_KEY，
     * 也可复用已有的 AI_API_KEY，后者正是 {@code langchain4j.openai.embedding-api-key} 的来源）。
     * 未配置任何变量名时回退到 langchain4j.openai.api-key。
     */
    public String resolveApiKey(String apiKeyEnv) {
        if (apiKeyEnv != null && !apiKeyEnv.isBlank()) {
            for (String candidate : apiKeyEnv.split(",")) {
                String name = candidate.trim();
                if (name.isEmpty()) {
                    continue;
                }
                String value = environment.getProperty(name);
                if (value == null || value.isBlank()) {
                    value = System.getenv(name);
                }
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
            return null;
        }
        return resolveDefaultApiKey();
    }

    /** 兼容回退：langchain4j.openai.api-key 或 DEEPSEEK_API_KEY */
    public String resolveDefaultApiKey() {
        String value = safeProperty("langchain4j.openai.api-key");
        if (value == null || value.isBlank()) {
            value = System.getenv("DEEPSEEK_API_KEY");
        }
        return value;
    }

    private String safeProperty(String key) {
        try {
            return environment.getProperty(key);
        } catch (Exception e) {
            return null;
        }
    }

    private String toJson(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            log.warn("模型 extraParams 序列化失败，已忽略: {}", e.getMessage());
            return null;
        }
    }

    private Map<String, Object> fromJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("模型 extraParams 反序列化失败，已忽略: {}", e.getMessage());
            return Map.of();
        }
    }
}
