package com.edumerge.ai.tutor;

import com.edumerge.ai.AiGeneratorBase;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import dev.langchain4j.memory.ChatMemory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

@Slf4j
@Component
public class TutorAgentLoop {

    private final ChatModel chatModel;
    private final StreamingChatModel streamingChatModel;
    private final ToolRegistry toolRegistry;
    private final PendingActionStore pendingActionStore;
    private final Function<String, ChatMemory> chatMemoryProvider;

    @Value("${app.tutor.agent.max-iterations:6}")
    private int maxIterations;

    @Value("${app.tutor.agent.max-wall-time-ms:120000}")
    private long maxWallTimeMs;

    public TutorAgentLoop(@Qualifier("chatLanguageModel") ChatModel chatModel,
                          @Qualifier("streamingChatLanguageModel") StreamingChatModel streamingChatModel,
                          ToolRegistry toolRegistry, PendingActionStore pendingActionStore,
                          @Qualifier("chatMemoryProvider") Function<String, ChatMemory> chatMemoryProvider) {
        this.chatModel = chatModel;
        this.streamingChatModel = streamingChatModel;
        this.toolRegistry = toolRegistry;
        this.pendingActionStore = pendingActionStore;
        this.chatMemoryProvider = chatMemoryProvider;
    }

    /** @return 最终回答文本（用于持久化），confirm/cancel/error 时返回 null */
    public String execute(ToolContext ctx, String userMessage, String docTitle,
                        SseEventWriter writer, AtomicBoolean cancelled, SecurityContext sc) {
        long startTime = System.currentTimeMillis();
        List<ToolSpecification> specs = toolRegistry.allSpecs();
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(buildSystemPrompt(ctx, docTitle)));

        // 加载对话历史，保持多轮上下文连贯
        try {
            ChatMemory memory = chatMemoryProvider.apply(ctx.sessionId() != null ? ctx.sessionId() : "");
            for (ChatMessage m : memory.messages()) {
                if (!(m instanceof SystemMessage)) {
                    messages.add(m);
                }
            }
        } catch (Exception e) {
            log.debug("Agent 加载对话历史失败，跳过: {}", e.getMessage());
        }

        messages.add(new UserMessage(userMessage));

        for (int i = 0; i < maxIterations; i++) {
            if (cancelled.get()) return null;
            if (System.currentTimeMillis() - startTime > maxWallTimeMs) {
                writer.writeError("Agent 执行超时，已中断");
                return null;
            }

            ChatResponse response;
            try {
                response = AiGeneratorBase.AI_CIRCUIT_BREAKER.execute(() ->
                        chatModel.chat(ChatRequest.builder()
                                .messages(messages)
                                .toolSpecifications(specs)
                                .build()));
            } catch (Exception e) {
                log.error("Agent LLM 调用失败: {}", e.getMessage());
                writer.writeError("AI 服务暂时不可用: " + e.getMessage());
                return null;
            }

            AiMessage aiMessage = response.aiMessage();
            messages.add(aiMessage);

            if (!aiMessage.hasToolExecutionRequests()) {
                return streamFinalAnswer(aiMessage.text(), messages, writer, cancelled, sc);
            }

            for (ToolExecutionRequest toolReq : aiMessage.toolExecutionRequests()) {
                if (cancelled.get()) return null;
                String toolName = toolReq.name();
                String displayName = toolRegistry.displayName(toolName);
                var tool = toolRegistry.get(toolName);

                if (tool != null && tool.requiresConfirmation()) {
                    String actionId = java.util.UUID.randomUUID().toString();
                    String description = buildConfirmDescription(toolName, toolReq.arguments());
                    writer.writePart("confirm_action", java.util.Map.of(
                            "actionId", actionId,
                            "toolName", toolName,
                            "description", description
                    ));
                    pendingActionStore.store(actionId, new PendingActionStore.PendingAction(
                            toolName, parseArgs(toolReq.arguments()),
                            ctx.userId(), ctx.docId(), ctx.docUuid(), ctx.sessionId(),
                            description
                    ));
                    return null;
                }

                writer.writeActivity("tool", displayName, "running", null);
                String result = toolRegistry.execute(toolName, toolReq.arguments(), ctx);
                writer.writeActivity("tool", displayName, "done", truncate(result, 80));

                messages.add(ToolExecutionResultMessage.from(toolReq, result));
            }
        }

        log.warn("Agent 达到最大迭代次数 {}", maxIterations);
        return streamFinalAnswer(null, messages, writer, cancelled, sc);
    }

    private String streamFinalAnswer(String directText, List<ChatMessage> messages,
                                    SseEventWriter writer, AtomicBoolean cancelled, SecurityContext sc) {
        if (directText != null && !directText.isBlank()) {
            writer.writeToken(directText);
            return directText;
        }

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        StringBuilder fullText = new StringBuilder();
        SecurityContextHolder.setContext(sc);

        streamingChatModel.chat(messages, new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String token) {
                fullText.append(token);
                writer.writeToken(token);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                latch.countDown();
            }

            @Override
            public void onError(Throwable error) {
                errorRef.set(error);
                latch.countDown();
            }
        });

        try {
            latch.await(120, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        if (errorRef.get() != null && !writer.isCancelled()) {
            writer.writeError("生成回答失败: " + errorRef.get().getMessage());
            return null;
        }
        return fullText.toString();
    }

    private String buildSystemPrompt(ToolContext ctx, String docTitle) {
        return """
                你是 EduMerge AI 学习助手，正在帮助学生复习文档「%s」。
                你可以使用工具来查看学生的学习数据并执行操作（出题、生成闪卡、生成笔记等）。

                核心原则 — 行动优先，必须调用工具：
                - 当学生想出题/做练习/测试 → 先调 get_outline_sections 获取章节ID，然后必须调 generate_quiz_for_section
                - 当学生想做闪卡/背知识点 → 先调 get_outline_sections，然后必须调 generate_cards_for_section
                - 当学生想总结笔记/整理考点 → 必须调 generate_exam_note
                - 绝对不要只说"我可以帮你出题"而不调用工具，必须实际执行
                - 使用合理默认值：未指定数量默认 10 道题/15 张卡；未指定章节则用第一个章节
                - 只在完全无法推断意图时才追问

                其他规则：
                - 先用工具获取真实数据，再基于数据回答，不要编造
                - 用通俗易懂的语言总结，像一位耐心的老师
                - 回答要简洁有条理
                - 查看数据后主动给出下一步建议
                """.formatted(docTitle != null ? docTitle : "未知文档");
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return null;
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }

    private String buildConfirmDescription(String toolName, String argumentsJson) {
        Map<String, Object> args = parseArgs(argumentsJson);
        return switch (toolName) {
            case "generate_quiz_for_section" -> {
                int count = args.containsKey("count") ? ((Number) args.get("count")).intValue() : 10;
                yield "为章节生成 " + count + " 道测验题";
            }
            case "generate_cards_for_section" -> {
                int count = args.containsKey("count") ? ((Number) args.get("count")).intValue() : 15;
                yield "为章节生成 " + count + " 张记忆闪卡";
            }
            case "generate_exam_note" -> "从对话中提取考点速记笔记";
            default -> "执行操作: " + toolName;
        };
    }

    private Map<String, Object> parseArgs(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) return Map.of();
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(argumentsJson, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
