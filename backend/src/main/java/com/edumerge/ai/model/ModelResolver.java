package com.edumerge.ai.model;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 模型解析器 —— 决定「这次生成到底用哪个模型」。
 *
 * <p>四级降级顺序：
 * <ol>
 *   <li>用户为该任务指定的模型</li>
 *   <li>用户的全局默认模型</li>
 *   <li>平台默认模型（{@code default_for} 命中）</li>
 *   <li>该任务能力要求下第一个可用模型</li>
 * </ol>
 * 任一环节拿到的模型若已停用 / 被删除 / Key 未配置 / 不满足任务能力要求，
 * 都会继续向下探测并记 WARN —— 保证「用户选错」永远不会让功能不可用。
 * userId 为 null（异步线程取不到）时直接从第 3 步开始。
 */
@Slf4j
@Component
public class ModelResolver {

    private final AiModelRegistry registry;
    private final ModelFactory modelFactory;
    private final ModelInstanceCache instanceCache;
    private final UserModelRoutingService routingService;

    public ModelResolver(AiModelRegistry registry,
                         ModelFactory modelFactory,
                         ModelInstanceCache instanceCache,
                         UserModelRoutingService routingService) {
        this.registry = registry;
        this.modelFactory = modelFactory;
        this.instanceCache = instanceCache;
        this.routingService = routingService;
    }

    /**
     * 解析出可直接调用的对话模型。
     * 开关关闭、无可用配置、实例构建失败时一律返回 fallback（平台默认实例）。
     */
    public ChatModel resolveChatModel(Long userId, AiTaskType taskType, ChatModel fallback) {
        Optional<ResolvedModel> resolved = resolveModel(userId, taskType);
        if (resolved.isEmpty()) {
            return fallback;
        }
        ResolvedModel model = resolved.get();
        try {
            return instanceCache.chatModel(model, taskType, () -> modelFactory.buildChat(model, taskType));
        } catch (Exception e) {
            log.warn("模型 {} 实例构建失败，回落平台默认: task={}, err={}", model.modelKey(), taskType, e.getMessage());
            return fallback;
        }
    }

    /** 流式版本的解析，语义同上 */
    public StreamingChatModel resolveStreamingChatModel(Long userId, AiTaskType taskType,
                                                        StreamingChatModel fallback) {
        Optional<ResolvedModel> resolved = resolveModel(userId, taskType);
        if (resolved.isEmpty()) {
            return fallback;
        }
        ResolvedModel model = resolved.get();
        try {
            return instanceCache.streamingChatModel(model, taskType,
                    () -> modelFactory.buildStreamingChat(model, taskType));
        } catch (Exception e) {
            log.warn("流式模型 {} 实例构建失败，回落平台默认: task={}, err={}", model.modelKey(), taskType, e.getMessage());
            return fallback;
        }
    }

    /**
     * 四级降级解析；返回空表示「没有命中任何用户/平台配置」，调用方应使用平台默认实例。
     * 用户自选开关关闭时直接返回空，等价于改造前行为。
     */
    public Optional<ResolvedModel> resolveModel(Long userId, AiTaskType taskType) {
        if (!registry.isUserSelectionEnabled()) {
            return Optional.empty();
        }

        if (userId != null) {
            Optional<ResolvedModel> taskLevel = lookupUserChoice(userId, taskType, taskType);
            if (taskLevel.isPresent()) {
                return taskLevel;
            }
            if (taskType != AiTaskType.DEFAULT) {
                Optional<ResolvedModel> globalDefault = lookupUserChoice(userId, AiTaskType.DEFAULT, taskType);
                if (globalDefault.isPresent()) {
                    return globalDefault;
                }
            }
        }

        Optional<ResolvedModel> platformDefault = registry.findPlatformDefault(taskType);
        if (platformDefault.isPresent()) {
            return platformDefault;
        }
        return registry.findFirstAvailable(taskType);
    }

    /**
     * 读取用户在某个任务类型上的选择并校验可用性。
     *
     * @param storedTaskType   查询用的任务类型（可能是 DEFAULT）
     * @param requiredTaskType 实际要执行的任务类型，能力校验以它为准
     */
    private Optional<ResolvedModel> lookupUserChoice(Long userId, AiTaskType storedTaskType,
                                                    AiTaskType requiredTaskType) {
        Optional<String> modelKey = routingService.findModelKey(userId, storedTaskType);
        if (modelKey.isEmpty()) {
            return Optional.empty();
        }
        Optional<ResolvedModel> found = registry.find(modelKey.get());
        if (found.isEmpty()) {
            log.warn("用户 {} 在 {} 选择的模型 {} 已不存在，继续下探",
                    userId, storedTaskType, modelKey.get());
            return Optional.empty();
        }
        ResolvedModel model = found.get();
        if (!model.available()) {
            log.warn("用户 {} 选择的模型 {} 当前不可用（环境变量 {} 未配置），继续下探",
                    userId, model.modelKey(), model.apiKeyEnv());
            return Optional.empty();
        }
        if (!model.supportsTask(requiredTaskType)) {
            log.warn("模型 {} 不满足任务 {} 的能力要求，继续下探",
                    model.modelKey(), requiredTaskType);
            return Optional.empty();
        }
        return Optional.of(model);
    }
}
