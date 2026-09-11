package com.edumerge.controller;

import com.edumerge.ai.model.AiModelRegistry;
import com.edumerge.ai.model.AiTaskType;
import com.edumerge.ai.model.ModelResolver;
import com.edumerge.ai.model.ResolvedModel;
import com.edumerge.ai.model.UserModelRoutingService;
import com.edumerge.common.result.Result;
import com.edumerge.dto.ModelOptionResponse;
import com.edumerge.dto.ModelOptionsResponse;
import com.edumerge.dto.ModelRoutingResponse;
import com.edumerge.dto.ModelRoutingSaveRequest;
import com.edumerge.dto.ModelTaskOptionResponse;
import com.edumerge.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 用户模型选择 API。
 *
 * <p>用户只能「选择」平台已配置的模型，不能接入自己的 API 与密钥。
 * 保存时服务端会二次校验模型可用性与任务能力匹配，不信任前端过滤结果。
 */
@Slf4j
@RestController
@RequestMapping("/me")
public class UserModelPreferenceController {

    private final AiModelRegistry registry;
    private final UserModelRoutingService routingService;
    private final ModelResolver modelResolver;

    public UserModelPreferenceController(AiModelRegistry registry,
                                         UserModelRoutingService routingService,
                                         ModelResolver modelResolver) {
        this.registry = registry;
        this.routingService = routingService;
        this.modelResolver = modelResolver;
    }

    /** GET /api/me/model-options —— 可选模型清单与可配置任务维度 */
    @GetMapping("/model-options")
    public Result<ModelOptionsResponse> modelOptions() {
        if (!registry.isUserSelectionEnabled()) {
            return Result.success(ModelOptionsResponse.builder()
                    .enabled(false)
                    .models(List.of())
                    .tasks(List.of())
                    .build());
        }

        List<ModelOptionResponse> models = registry.listSelectable().stream()
                .map(m -> ModelOptionResponse.builder()
                        .modelKey(m.modelKey())
                        .displayName(m.displayName())
                        .subtitle(m.subtitle())
                        .provider(m.provider())
                        .tier(m.tier())
                        .capabilities(m.capabilities().stream().map(Enum::name).toList())
                        .build())
                .toList();

        List<ModelTaskOptionResponse> tasks = Arrays.stream(AiTaskType.selectable())
                .map(t -> ModelTaskOptionResponse.builder()
                        .taskType(t.name())
                        .label(t.getLabel())
                        .requiredCapability(t.getRequiredCapability().map(Enum::name).orElse(null))
                        .platformDefaultModelKey(registry.findPlatformDefault(t)
                                .map(ResolvedModel::modelKey).orElse(null))
                        .build())
                .toList();

        return Result.success(ModelOptionsResponse.builder()
                .enabled(true)
                .models(models)
                .tasks(tasks)
                .build());
    }

    /** GET /api/me/model-routing —— 当前选择与实际生效情况 */
    @GetMapping("/model-routing")
    public Result<ModelRoutingResponse> routing() {
        return Result.success(buildRouting(SecurityUtils.getCurrentUserId()));
    }

    /** PUT /api/me/model-routing —— 覆盖保存选择 */
    @PutMapping("/model-routing")
    public Result<ModelRoutingResponse> save(@RequestBody ModelRoutingSaveRequest request) {
        if (!registry.isUserSelectionEnabled()) {
            return Result.fail("当前未开放模型自选");
        }
        Long userId = SecurityUtils.getCurrentUserId();
        Map<AiTaskType, String> routing = new LinkedHashMap<>();

        String defaultKey = trimToNull(request.getDefaultModelKey());
        if (defaultKey != null) {
            String error = validateChoice(defaultKey, AiTaskType.DEFAULT);
            if (error != null) {
                return Result.fail(error);
            }
            routing.put(AiTaskType.DEFAULT, defaultKey);
        }

        if (request.getTaskOverrides() != null) {
            for (Map.Entry<String, String> entry : request.getTaskOverrides().entrySet()) {
                String modelKey = trimToNull(entry.getValue());
                if (modelKey == null) {
                    continue;
                }
                AiTaskType taskType = parseTaskType(entry.getKey());
                if (taskType == null) {
                    return Result.fail("未知的任务类型: " + entry.getKey());
                }
                if (taskType == AiTaskType.DEFAULT) {
                    return Result.fail("全局默认请使用 defaultModelKey 字段");
                }
                if (taskType == AiTaskType.VISION) {
                    return Result.fail("「" + taskType.getLabel() + "」为内部任务，不支持单独指定模型");
                }
                String error = validateChoice(modelKey, taskType);
                if (error != null) {
                    return Result.fail(error);
                }
                routing.put(taskType, modelKey);
            }
        }

        routingService.save(userId, routing);
        log.info("[模型偏好] 用户 {} 更新模型选择: {}", userId, routing);
        return Result.success(buildRouting(userId));
    }

    // ===== 内部工具 =====

    private ModelRoutingResponse buildRouting(Long userId) {
        boolean enabled = registry.isUserSelectionEnabled();
        Map<AiTaskType, String> stored = routingService.getRouting(userId);

        Map<String, String> overrides = new LinkedHashMap<>();
        List<String> unavailable = new ArrayList<>();
        for (Map.Entry<AiTaskType, String> entry : stored.entrySet()) {
            if (entry.getKey() != AiTaskType.DEFAULT) {
                overrides.put(entry.getKey().name(), entry.getValue());
            }
            Optional<ResolvedModel> model = registry.find(entry.getValue());
            if (model.isEmpty() || !model.get().available()) {
                if (!unavailable.contains(entry.getValue())) {
                    unavailable.add(entry.getValue());
                }
            }
        }

        Map<String, String> effective = new LinkedHashMap<>();
        if (enabled) {
            for (AiTaskType taskType : AiTaskType.selectable()) {
                modelResolver.resolveModel(userId, taskType)
                        .ifPresent(m -> effective.put(taskType.name(), m.modelKey()));
            }
        }

        return ModelRoutingResponse.builder()
                .enabled(enabled)
                .defaultModelKey(stored.get(AiTaskType.DEFAULT))
                .taskOverrides(overrides)
                .effectiveModelKeys(effective)
                .unavailableModelKeys(unavailable)
                .build();
    }

    /** 严格解析任务类型：宽松解析会把非法值静默转成 DEFAULT，这里必须识别出非法输入 */
    private AiTaskType parseTaskType(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        try {
            return AiTaskType.valueOf(code.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 校验用户选择是否合法，返回 null 表示通过 */
    private String validateChoice(String modelKey, AiTaskType taskType) {
        Optional<ResolvedModel> found = registry.find(modelKey);
        if (found.isEmpty()) {
            return "模型不存在或已停用: " + modelKey;
        }
        ResolvedModel model = found.get();
        if (model.internalOnly()) {
            return "模型「" + model.label() + "」不可选择";
        }
        if (!model.available()) {
            return "模型「" + model.label() + "」当前不可用";
        }
        if (!model.supportsTask(taskType)) {
            return "模型「" + model.label() + "」不支持「" + taskType.getLabel() + "」所需的能力";
        }
        return null;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
