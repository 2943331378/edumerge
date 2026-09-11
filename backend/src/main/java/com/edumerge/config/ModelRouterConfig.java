package com.edumerge.config;

import com.edumerge.ai.model.AiTaskType;
import com.edumerge.ai.model.DelegatingChatModel;
import com.edumerge.ai.model.DelegatingStreamingChatModel;
import com.edumerge.ai.model.ModelResolver;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 模型路由配置 —— 把业务代码注入的模型 Bean 替换为「路由型代理」。
 *
 * <p>这一层是「平台默认模型」与「按用户切换」之间的接缝：业务代码仍然注入
 * {@code @Qualifier("contentChatModel")}，但拿到的是一个空壳代理，调用时按
 * 「当前用户 + 本实例绑定的任务类型」解析出真实模型。因此本次改造对
 * 16 处注入点零改动。
 *
 * <p>代理绑定的任务类型：
 * <ul>
 *   <li>contentChatModel / streamingContentChatModel → {@link AiTaskType#CONTENT}</li>
 *   <li>flashcardChatModel → {@link AiTaskType#FLASHCARD}</li>
 *   <li>examChatModel → {@link AiTaskType#EXAM}</li>
 *   <li>agentChatModel / agentStreamingChatModel → {@link AiTaskType#AGENT}</li>
 * </ul>
 * OUTLINE / SLIDE_PAGE / VISION 暂未开放用户自选（涉及长输出裁剪与异步链路），
 * 见 {@code docs/AI-MODEL-SELECTION-PLAN.md} 第 6.2 节。
 */
@Configuration
public class ModelRouterConfig {

    @Bean("contentChatModel")
    public ChatModel contentChatModel(ModelResolver resolver,
                                      @Qualifier("platformContentChatModel") ChatModel fallback) {
        return new DelegatingChatModel(AiTaskType.CONTENT, resolver, fallback);
    }

    @Bean("streamingContentChatModel")
    public StreamingChatModel streamingContentChatModel(
            ModelResolver resolver,
            @Qualifier("platformStreamingContentChatModel") StreamingChatModel fallback) {
        return new DelegatingStreamingChatModel(AiTaskType.CONTENT, resolver, fallback);
    }

    @Bean("flashcardChatModel")
    public ChatModel flashcardChatModel(ModelResolver resolver,
                                        @Qualifier("platformFlashcardChatModel") ChatModel fallback) {
        return new DelegatingChatModel(AiTaskType.FLASHCARD, resolver, fallback);
    }

    @Bean("examChatModel")
    public ChatModel examChatModel(ModelResolver resolver,
                                   @Qualifier("platformExamChatModel") ChatModel fallback) {
        return new DelegatingChatModel(AiTaskType.EXAM, resolver, fallback);
    }

    @Bean("agentChatModel")
    public ChatModel agentChatModel(ModelResolver resolver,
                                    @Qualifier("platformAgentChatModel") ChatModel fallback) {
        return new DelegatingChatModel(AiTaskType.AGENT, resolver, fallback);
    }

    @Bean("agentStreamingChatModel")
    public StreamingChatModel agentStreamingChatModel(
            ModelResolver resolver,
            @Qualifier("platformAgentStreamingChatModel") StreamingChatModel fallback) {
        return new DelegatingStreamingChatModel(AiTaskType.AGENT, resolver, fallback);
    }
}
