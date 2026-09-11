package com.edumerge.ai.model;

import com.edumerge.security.SecurityUtils;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * 路由型代理 ChatModel。
 *
 * <p>它本身不持有任何模型配置，每次调用时按「当前用户 + 本实例绑定的任务类型」
 * 解析出真正的模型再转发。这样业务代码里的 {@code @Qualifier("contentChatModel")}
 * 注入点一个都不用改，切换模型的逻辑被收敛在配置层。
 *
 * <p><b>解析失败回落 fallback，但调用失败不回落</b> —— 前者是配置问题（可安全兜底），
 * 后者若兜底重试会造成重复调用与重复计费，应把异常交给上层处理。
 */
@Slf4j
public class DelegatingChatModel implements ChatModel {

    private final AiTaskType taskType;
    private final ModelResolver resolver;
    private final ChatModel fallback;

    public DelegatingChatModel(AiTaskType taskType, ModelResolver resolver, ChatModel fallback) {
        this.taskType = taskType;
        this.resolver = resolver;
        this.fallback = fallback;
    }

    @Override
    public ChatResponse chat(ChatRequest chatRequest) {
        ChatModel target = resolver.resolveChatModel(currentUserId(), taskType, fallback);
        return target.chat(chatRequest);
    }

    public AiTaskType taskType() {
        return taskType;
    }

    /**
     * 优先取显式上下文（跨线程传递过来的），缺失时回退到 SecurityContext，
     * 兼容未显式设置上下文的调用路径；再取不到则按「未登录」处理，走平台默认。
     */
    static Long currentUserId() {
        Long userId = ModelContextHolder.getUserId();
        if (userId != null) {
            return userId;
        }
        try {
            return SecurityUtils.getCurrentUserId();
        } catch (Exception e) {
            return null;
        }
    }
}
