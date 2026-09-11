package com.edumerge.ai.model;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 模型实例工厂 —— 按注册表条目 + 任务采样参数构建真正的 LangChain4j 模型。
 *
 * <p>三条关键规则：
 * <ol>
 *   <li><b>maxTokens 取 min(任务期望, 模型上限)</b>：避免把 32768 打到上限 4096 的模型上</li>
 *   <li><b>私有参数按模型隔离</b>：{@code thinking} 只挂在声明了它的模型上，换模型自动不带</li>
 *   <li><b>不支持采样的模型不下发 temperature/topP</b>：reasoner 类模型会因此报错</li>
 * </ol>
 */
@Slf4j
@Component
public class ModelFactory {

    private final AiModelRegistry registry;

    public ModelFactory(AiModelRegistry registry) {
        this.registry = registry;
    }

    /** 构建同步对话模型 */
    public ChatModel buildChat(ResolvedModel model, AiTaskType taskType) {
        String apiKey = requireApiKey(model);
        TaskSamplingProfile profile = TaskSamplingProfile.forTask(taskType);
        Integer maxTokens = profile.resolveMaxTokens(model.maxOutputTokens());
        boolean sampling = model.supportsSampling();

        var builder = OpenAiChatModel.builder()
                .baseUrl(model.baseUrl())
                .apiKey(apiKey)
                .modelName(model.modelName())
                .timeout(Duration.ofSeconds(profile.timeoutSeconds()));
        if (maxTokens != null) {
            builder.maxTokens(maxTokens);
        }
        if (sampling && profile.temperature() != null) {
            builder.temperature(profile.temperature());
        }
        if (sampling && profile.topP() != null) {
            builder.topP(profile.topP());
        }
        if (!model.extraParams().isEmpty()) {
            builder.customParameters(model.extraParams());
        }

        log.info("构建对话模型: key={} model={} task={} maxTokens={} temperature={} extraParams={}",
                model.modelKey(), model.modelName(), taskType, maxTokens,
                sampling ? profile.temperature() : null, model.extraParams().keySet());
        return builder.build();
    }

    /** 构建流式对话模型 */
    public StreamingChatModel buildStreamingChat(ResolvedModel model, AiTaskType taskType) {
        String apiKey = requireApiKey(model);
        TaskSamplingProfile profile = TaskSamplingProfile.forTask(taskType);
        Integer maxTokens = profile.resolveMaxTokens(model.maxOutputTokens());
        boolean sampling = model.supportsSampling();

        var builder = OpenAiStreamingChatModel.builder()
                .baseUrl(model.baseUrl())
                .apiKey(apiKey)
                .modelName(model.modelName())
                .timeout(Duration.ofSeconds(profile.timeoutSeconds()));
        if (maxTokens != null) {
            builder.maxTokens(maxTokens);
        }
        if (sampling && profile.temperature() != null) {
            builder.temperature(profile.temperature());
        }
        if (sampling && profile.topP() != null) {
            builder.topP(profile.topP());
        }
        if (!model.extraParams().isEmpty()) {
            builder.customParameters(model.extraParams());
        }

        log.info("构建流式对话模型: key={} model={} task={} maxTokens={}",
                model.modelKey(), model.modelName(), taskType, maxTokens);
        return builder.build();
    }

    private String requireApiKey(ResolvedModel model) {
        String apiKey = registry.resolveApiKey(model.apiKeyEnv());
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "模型 " + model.modelKey() + " 的 API Key 未配置（环境变量: " + model.apiKeyEnv() + "）");
        }
        return apiKey;
    }
}
