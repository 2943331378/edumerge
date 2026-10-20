package com.edumerge.ai.tutor;

import com.edumerge.common.util.ErrorMessages;
import com.edumerge.ai.AiGeneratorBase;
import com.edumerge.service.LearnerMemoryService;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.ToolChoice;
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
import java.util.function.BooleanSupplier;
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
    private final LearnerMemoryService learnerMemoryService;

    @Value("${app.tutor.agent.max-iterations:6}")
    private int maxIterations;

    @Value("${app.tutor.agent.max-wall-time-ms:120000}")
    private long maxWallTimeMs;

    @Value("${app.tutor.agent.tool-choice:auto}")
    private String toolChoiceConfig;

    /**
     * 成本计量器（电表）。Agent 一轮任务可能发起 1 次规划 + N 轮工具调用 + 1 次流式收尾，
     * 是所有动作里最贵的（权重 25），不计量就等于成本盲区。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.edumerge.quota.UsageMeter usageMeter;

    public TutorAgentLoop(@Qualifier("agentChatModel") ChatModel chatModel,
                          @Qualifier("agentStreamingChatModel") StreamingChatModel streamingChatModel,
                          ToolRegistry toolRegistry, PendingActionStore pendingActionStore,
                          @Qualifier("chatMemoryProvider") Function<String, ChatMemory> chatMemoryProvider,
                          LearnerMemoryService learnerMemoryService) {
        this.chatModel = chatModel;
        this.streamingChatModel = streamingChatModel;
        this.toolRegistry = toolRegistry;
        this.pendingActionStore = pendingActionStore;
        this.chatMemoryProvider = chatMemoryProvider;
        this.learnerMemoryService = learnerMemoryService;
    }

    /** @return 最终回答文本（用于持久化），confirm/cancel/clarify/error 时返回 null */
    public String execute(ToolContext ctx, String userMessage, String docTitle,
                        SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext sc) {
        long startTime = System.currentTimeMillis();

        // 首轮：生成工具 + 澄清工具（意图模糊时用于询问用户）
        List<ToolSpecification> specs = new ArrayList<>(toolRegistry.generationSpecs());
        specs.add(toolRegistry.getSpec("ask_clarify"));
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
            if (isCancelled.getAsBoolean()) return null;
            if (System.currentTimeMillis() - startTime > maxWallTimeMs) {
                writer.writeError("Agent 执行超时，已中断");
                return null;
            }

            // 首轮仅 3 个生成工具 + 强化 Prompt，v4-pro 在 auto 下即可正确调用
            ToolChoice tc = ToolChoice.AUTO;
            List<ToolSpecification> roundSpecs = (i == 0) ? specs : toolRegistry.allSpecs();

            long iterStart = System.currentTimeMillis();
            ChatResponse response;
            try {
                response = AiGeneratorBase.AI_CIRCUIT_BREAKER.execute(() ->
                        chatModel.chat(ChatRequest.builder()
                                .messages(messages)
                                .toolSpecifications(roundSpecs)
                                .toolChoice(tc)
                                .build()));
            } catch (Exception e) {
                log.error("Agent LLM 调用失败: {}", e.getMessage());
                writer.writeError("AI 服务暂时不可用，请稍后重试（错误编号：" + ErrorMessages.traceRef() + "）");
                return null;
            }
            long llmMs = System.currentTimeMillis() - iterStart;
            meterAgent(response, "OK");

            AiMessage aiMessage = response.aiMessage();
            messages.add(aiMessage);

            if (!aiMessage.hasToolExecutionRequests()) {
                log.info("Agent: iter={}, llm_ms={}, tools=0 → final_answer", i, llmMs);
                return streamFinalAnswer(aiMessage.text(), messages, writer, isCancelled, sc);
            }

            for (ToolExecutionRequest toolReq : aiMessage.toolExecutionRequests()) {
                if (isCancelled.getAsBoolean()) return null;
                String toolName = toolReq.name();
                String displayName = toolRegistry.displayName(toolName);
                var tool = toolRegistry.get(toolName);

                log.info("Agent: iter={}, llm_ms={}, tool={}", i, llmMs, toolName);

                // 澄清轮: emit clarify part 让前端渲染可点击芯片
                if ("ask_clarify".equals(toolName)) {
                    String result = toolRegistry.execute(toolName, toolReq.arguments(), ctx);
                    writer.writePart("clarify", parseArgs(result));
                    return null;
                }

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
        return streamFinalAnswer(null, messages, writer, isCancelled, sc);
    }

    private String streamFinalAnswer(String directText, List<ChatMessage> messages,
                                    SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext sc) {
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
                meterAgent(completeResponse, "OK");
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
            writer.writeError("生成回答失败，请稍后重试（错误编号：" + ErrorMessages.traceRef() + "）");
            return null;
        }
        return fullText.toString();
    }

    private String buildSystemPrompt(ToolContext ctx, String docTitle) {
        String base = """
                你是 EduMerge AI 学习助手，学生正在学习文档「%s」。
                你的核心职责是调用工具来完成学生请求，而不是自己生成内容。

                ⚠️ 铁律 — 违反即错误：
                1. 当学生想出题/做练习/测试/刷题 → 直接调用 generate_quiz_for_section，不要写任何文字
                2. 当学生想做闪卡/背知识点 → 直接调用 generate_cards_for_section
                3. 当学生想总结笔记/整理考点 → 直接调用 generate_exam_note
                4. 禁止在文本回复中写题目！写题目 = 严重违规。题目必须通过工具生成
                5. 不要先说"好的我来出题"再写文字，不要说任何话，直接执行工具调用
                6. 如果不知道该调用哪个工具，选最相关的那个，不要犹豫
                7. 所有参数都有合理默认值，不传也能正常工作
                8. 当学生请求模糊（如"帮我复习"、"出点题"但不说类型/数量/范围）→ 调用 ask_clarify 提供2-4个可点击选项让学生明确意图，不要猜

                调用工具后系统会自动处理确认和执行流程，你不需要解释接下来会发生什么。
                """.formatted(docTitle != null ? docTitle : "未知文档");

        // Phase 3: 注入长期记忆摘要
        if (ctx.userId() != null) {
            try {
                String memorySummary = learnerMemoryService.getMemorySummary(ctx.userId(), ctx.docId());
                if (!memorySummary.isBlank()) {
                    base += "\n\n📋 关于这位学生的长期学习记忆（基于历史数据）:\n" + memorySummary
                          + "\n请利用以上信息为学生提供个性化指导。薄弱点多提醒练习，偏好简短则言简意赅。";
                }
            } catch (Exception e) {
                log.debug("加载记忆摘要失败: {}", e.getMessage());
            }
        }

        return base;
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

    /**
     * 解析 toolChoice 配置为 LangChain4j ToolChoice 枚举。
     * 默认 "auto"，可配置为 "required" 或 "none"。
     * "required" 强制模型必须调用工具（可用于解决 DeepSeek 不主动调生成工具的问题）。
     */
    private ToolChoice resolveToolChoice() {
        if (toolChoiceConfig == null) return ToolChoice.AUTO;
        return switch (toolChoiceConfig.trim().toLowerCase()) {
            case "required" -> ToolChoice.REQUIRED;
            case "none" -> ToolChoice.NONE;
            default -> ToolChoice.AUTO;
        };
    }

    /**
     * 记录 Agent 单次模型调用的成本。
     *
     * <p>注意这里记的是「每次调用一条」，不是「一轮任务一条」——Agent 的成本正是由
     * 多轮工具调用堆出来的，按任务聚合反而看不出钱花在哪一轮。
     */
    private void meterAgent(ChatResponse response, String status) {
        var meter = this.usageMeter;
        if (meter == null) {
            return;
        }
        try {
            Long userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
            if (userId == null) {
                return;
            }
            String modelName = null;
            Integer inputTokens = null;
            Integer outputTokens = null;
            if (response != null && response.metadata() != null) {
                modelName = response.metadata().modelName();
                var usage = response.metadata().tokenUsage();
                if (usage != null) {
                    inputTokens = usage.inputTokenCount();
                    outputTokens = usage.outputTokenCount();
                }
            }
            meter.record(userId, com.edumerge.quota.QuotaKind.AGENT_RUN, modelName,
                    inputTokens, outputTokens, status);
        } catch (Exception e) {
            // 埋点失败绝不能影响用户的对话
            log.debug("Agent 成本埋点失败: {}", e.getMessage());
        }
    }

}
