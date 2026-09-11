package com.edumerge.ai.model;

import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import lombok.extern.slf4j.Slf4j;

/**
 * 路由型代理 StreamingChatModel，语义与 {@link DelegatingChatModel} 一致。
 *
 * <p>用于笔记 / 思维导图的 SSE 逐字推送等场景。
 */
@Slf4j
public class DelegatingStreamingChatModel implements StreamingChatModel {

    private final AiTaskType taskType;
    private final ModelResolver resolver;
    private final StreamingChatModel fallback;

    public DelegatingStreamingChatModel(AiTaskType taskType, ModelResolver resolver,
                                        StreamingChatModel fallback) {
        this.taskType = taskType;
        this.resolver = resolver;
        this.fallback = fallback;
    }

    @Override
    public void chat(ChatRequest chatRequest, StreamingChatResponseHandler handler) {
        StreamingChatModel target = resolver.resolveStreamingChatModel(
                DelegatingChatModel.currentUserId(), taskType, fallback);
        target.chat(chatRequest, handler);
    }

    public AiTaskType taskType() {
        return taskType;
    }
}
