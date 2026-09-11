package com.edumerge.ai.model;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 模型实例缓存。
 *
 * <p>必须缓存：{@code OpenAiChatModel.builder().build()} 内部会创建 HTTP 客户端与重试器，
 * 每次请求都新建会在高并发下打爆连接池。
 *
 * <p>缓存键包含 {@code configVersion}，模型配置变更后新键自动落到新实例，
 * 旧实例不再被访问 —— <b>刻意不做主动失效</b>，避免正在执行的生成任务中途被换掉模型。
 */
@Slf4j
@Component
public class ModelInstanceCache {

    /** 实例数量上限：量级为「模型数 × 任务类型数」，256 足够 */
    private static final int MAX_ENTRIES = 256;

    private final Map<String, ChatModel> chatModels = new ConcurrentHashMap<>();
    private final Map<String, StreamingChatModel> streamingModels = new ConcurrentHashMap<>();

    public ChatModel chatModel(ResolvedModel model, AiTaskType taskType, Supplier<ChatModel> factory) {
        ChatModel cached = chatModels.get(cacheKey(model, taskType));
        if (cached != null) {
            return cached;
        }
        guardSize(chatModels.size(), streamingModels.size());
        return chatModels.computeIfAbsent(cacheKey(model, taskType), k -> factory.get());
    }

    public StreamingChatModel streamingChatModel(ResolvedModel model, AiTaskType taskType,
                                                 Supplier<StreamingChatModel> factory) {
        StreamingChatModel cached = streamingModels.get(cacheKey(model, taskType));
        if (cached != null) {
            return cached;
        }
        guardSize(chatModels.size(), streamingModels.size());
        return streamingModels.computeIfAbsent(cacheKey(model, taskType), k -> factory.get());
    }

    private String cacheKey(ResolvedModel model, AiTaskType taskType) {
        return model.modelKey() + "|" + model.configVersion() + "|" + taskType.name();
    }

    private void guardSize(int chatSize, int streamingSize) {
        if (chatSize < MAX_ENTRIES && streamingSize < MAX_ENTRIES) {
            return;
        }
        synchronized (this) {
            if (chatModels.size() >= MAX_ENTRIES) {
                chatModels.clear();
            }
            if (streamingModels.size() >= MAX_ENTRIES) {
                streamingModels.clear();
            }
            log.warn("模型实例缓存达到上限 {}，已清空重建", MAX_ENTRIES);
        }
    }
}
