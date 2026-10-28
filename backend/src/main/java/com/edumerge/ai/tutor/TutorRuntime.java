package com.edumerge.ai.tutor;

import com.edumerge.ai.AiRagService;
import com.edumerge.ai.CitationSources;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.enums.TutorMode;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.ConversationService;
import com.edumerge.service.DocumentOutlineService;
import com.edumerge.service.DocumentService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class TutorRuntime {

    private final IntentRouter intentRouter;
    private final AiRagService aiRagService;
    private final TutorAgentLoop agentLoop;
    private final DocumentService documentService;
    private final ChatHistoryMapper chatHistoryMapper;
    private final ConversationService conversationService;
    private final FlashcardMapper flashcardMapper;
    private final DocumentOutlineService outlineService;
    private final ObjectMapper objectMapper;

    // 模糊消息模式：短、缺具体参数、纯意图动词
    private static final List<String> AMBIGUOUS_PATTERNS = List.of(
            "帮我复习", "整理一下", "出点题", "讲讲", "帮我学",
            "复习", "练习", "学这个", "帮我弄", "总结",
            "出题", "帮我准备", "做点题", "刷题", "背一下",
            "帮我", "回顾", "梳理", "归纳"
    );

    public TutorRuntime(IntentRouter intentRouter, AiRagService aiRagService,
                        TutorAgentLoop agentLoop, DocumentService documentService,
                        ChatHistoryMapper chatHistoryMapper, ConversationService conversationService,
                        FlashcardMapper flashcardMapper,
                        DocumentOutlineService outlineService,
                        ObjectMapper objectMapper) {
        this.intentRouter = intentRouter;
        this.aiRagService = aiRagService;
        this.agentLoop = agentLoop;
        this.documentService = documentService;
        this.chatHistoryMapper = chatHistoryMapper;
        this.conversationService = conversationService;
        this.flashcardMapper = flashcardMapper;
        this.outlineService = outlineService;
        this.objectMapper = objectMapper;
    }

    public void handle(String message, String docUuid, String sessionId, Long docId,
                       String activityType, String contextHint, TutorMode mode, String sectionId,
                       SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext securityContext) {
        long start = System.currentTimeMillis();
        String runId = UUID.randomUUID().toString().substring(0, 8);
        MDC.put("runId", runId);
        try {
            _handle(runId, message, docUuid, sessionId, docId, activityType,
                    contextHint, mode, sectionId, writer, isCancelled, securityContext, start);
        } finally {
            MDC.remove("runId");
        }
    }

    /**
     * 学科空间对话（v2）：检索与工具的作用域 = 学科内全部文档。
     * FAST 路径走跨文档 RAG；AGENT 路径 ToolContext 携带 subjectId + 文档 UUID 列表，
     * 检索/统计类工具按学科分支执行，生成类工具降级提示。
     */
    public void handleSubject(String message, Long subjectId, List<String> subjectDocUuids, String sessionId,
                              String activityType, String contextHint, TutorMode mode,
                              SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext securityContext,
                              com.edumerge.service.SubjectService subjectService) {
        long start = System.currentTimeMillis();
        String runId = UUID.randomUUID().toString().substring(0, 8);
        MDC.put("runId", runId);
        try {
            Long userId = null;
            try { userId = SecurityUtils.getCurrentUserId(); } catch (Exception ignored) {}

            com.edumerge.entity.Subject subject = null;
            try { subject = subjectService.verifyOwnership(subjectId); } catch (Exception e) {
                writer.writeError("无权访问此学科空间");
                writer.writeDoneAndComplete("ERROR", System.currentTimeMillis() - start);
                return;
            }

            if (isAmbiguous(message)) {
                handleClarify(runId, message, null, userId, writer, start);
                return;
            }

            // 学科模式视作「有上下文」：用 subject 标记占位，避免短消息被路由到 CLARIFY
            IntentRouter.Intent intent = intentRouter.classify(message, "subject:" + subjectId, null);
            log.info("学科对话路由: path={}, subjectId={}, msgLen={}", intent, subjectId, message.length());

            switch (intent) {
                case FAST -> handleSubjectFast(message, subjectId, subjectDocUuids, sessionId,
                        activityType, contextHint, mode, writer, isCancelled, start);
                case AGENT -> handleSubjectAgent(message, subjectId, subjectDocUuids, sessionId,
                        subject != null ? subject.getName() : null,
                        activityType, contextHint, mode, writer, isCancelled, securityContext, start);
                case CLARIFY -> handleClarify(runId, message, null, userId, writer, start);
            }
        } finally {
            MDC.remove("runId");
        }
    }

    private void handleSubjectFast(String message, Long subjectId, List<String> docUuids, String sessionId,
                                   String activityType, String contextHint, TutorMode mode,
                                   SseEventWriter writer, BooleanSupplier isCancelled, long start) {
        writer.writeActivity("retrieve", "跨文档检索资料片段", "running", null);

        AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesRef = new AtomicReference<>(List.of());
        CountDownLatch streamDone = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        aiRagService.chatStreamForSubject(message, docUuids, subjectId, sessionId, activityType, contextHint,
                new StreamingChatResponseHandler() {
                    @Override
                    public void onPartialResponse(String token) {
                        writer.writeToken(token);
                    }

                    @Override
                    public void onCompleteResponse(ChatResponse aiResponse) {
                        try {
                            writer.writeSources(buildSources(matchesRef.get()));
                        } catch (Exception e) {
                            log.error("学科 FAST sources 构建失败: {}", e.getMessage());
                        } finally {
                            streamDone.countDown();
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        errorRef.set(error);
                        streamDone.countDown();
                    }
                }, matchesRef, mode);

        if (!writer.isCancelled()) {
            List<EmbeddingMatch<TextSegment>> matches = matchesRef.get();
            double maxScore = matches.stream().mapToDouble(EmbeddingMatch::score).max().orElse(0);
            AiRagService.RetrievalTiming timing = aiRagService.getLastRetrievalTiming();
            String detail = "命中 " + matches.size() + " 段 · 最高相关 " + String.format("%.2f", maxScore);
            if (timing != null) detail += " · 耗时 " + timing.totalMs() + "ms";
            writer.writeActivity("retrieve", "跨文档检索完成", "done", detail);
        }

        try {
            streamDone.await(600, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        if (errorRef.get() != null && !writer.isCancelled()) {
            String errMsg = errorRef.get().getMessage();
            writer.writeError(errMsg != null ? errMsg : "生成失败");
        }

        long totalMs = System.currentTimeMillis() - start;
        log.info("学科对话完成: path=FAST, total_ms={}", totalMs);
        writer.writeDoneAndComplete("FAST", totalMs);
    }

    private void handleSubjectAgent(String message, Long subjectId, List<String> docUuids, String sessionId,
                                    String subjectName, String activityType, String contextHint, TutorMode mode,
                                    SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext sc, long start) {
        Long userId = null;
        try { userId = SecurityUtils.getCurrentUserId(); } catch (Exception ignored) {}

        ToolContext ctx = ToolContext.ofSubject(userId, subjectId, docUuids, sessionId, mode);
        SecurityContextHolder.setContext(sc);
        long agentStart = System.currentTimeMillis();
        String answer = agentLoop.execute(ctx, message, subjectName, writer, isCancelled, sc);
        long agentMs = System.currentTimeMillis() - agentStart;

        // 持久化：doc_uuid 存 "subject:{id}" 标记（与 v1 学科对话一致）
        if (answer != null && sessionId != null && !sessionId.isBlank()) {
            try {
                String title = message.length() > 40 ? message.substring(0, 40) + "..." : message;
                conversationService.ensure(sessionId, userId, title, null, "subject:" + subjectId);
                ChatHistory record = ChatHistory.builder()
                        .userId(userId).sessionId(sessionId)
                        .query(message).response(answer)
                        .retrievedDocuments(0).deleted(0)
                        .activityType(activityType)
                        .mode(mode != null ? mode.name() : null)
                        .build();
                chatHistoryMapper.insert(record);
            } catch (Exception e) {
                log.error("学科 Agent 对话持久化失败: {}", e.getMessage());
            }
        }

        if (!writer.isCancelled()) {
            long totalMs = System.currentTimeMillis() - start;
            log.info("学科对话完成: path=AGENT, agent_ms={}, answer_len={}", agentMs, answer != null ? answer.length() : 0);
            writer.writeDoneAndComplete("AGENT", totalMs);
        }
    }

    private void _handle(String runId, String message, String docUuid, String sessionId, Long docId,
                       String activityType, String contextHint, TutorMode mode, String sectionId,
                       SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext securityContext,
                       long start) {
        // ═══════ 歧义检测（路由前）—— 所有消息必经此关 ═══════
        Long userId = null;
        try { userId = SecurityUtils.getCurrentUserId(); } catch (Exception ignored) {}
        if (isAmbiguous(message)) {
            handleClarify(runId, message, docId, userId, writer, start);
            return;
        }

        IntentRouter.Intent intent = intentRouter.classify(message, docUuid, sectionId);
        log.info("路由: path={}, msgLen={}", intent, message.length());

        switch (intent) {
            case FAST -> handleFast(message, docUuid, sessionId, docId, activityType,
                    contextHint, mode, sectionId, writer, isCancelled, securityContext, start);
            case AGENT -> handleAgent(message, docUuid, sessionId, docId, activityType,
                    contextHint, mode, sectionId, writer, isCancelled, securityContext, start);
            case CLARIFY -> handleClarify(runId, message, docId, userId, writer, start);
        }
    }

    private void handleFast(String message, String docUuid, String sessionId, Long docId,
                            String activityType, String contextHint, TutorMode mode, String sectionId,
                            SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext sc, long start) {
        writer.writeActivity("retrieve", "检索文档片段", "running", null);

        AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesRef = new AtomicReference<>(List.of());
        CountDownLatch streamDone = new CountDownLatch(1);
        AtomicReference<Throwable> errorRef = new AtomicReference<>();

        SecurityContextHolder.setContext(sc);
        aiRagService.chatStream(message, docUuid, sessionId, docId, activityType, contextHint,
                new StreamingChatResponseHandler() {
                    @Override
                    public void onPartialResponse(String token) {
                        writer.writeToken(token);
                    }

                    @Override
                    public void onCompleteResponse(ChatResponse aiResponse) {
                        try {
                            List<EmbeddingMatch<TextSegment>> matches = matchesRef.get();
                            List<Map<String, Object>> sources = buildSources(matches);
                            writer.writeSources(sources);
                        } catch (Exception e) {
                            log.error("FAST sources 构建失败: {}", e.getMessage());
                        } finally {
                            streamDone.countDown();
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        errorRef.set(error);
                        streamDone.countDown();
                    }
                }, matchesRef, mode, sectionId);

        if (!writer.isCancelled()) {
            List<EmbeddingMatch<TextSegment>> matches = matchesRef.get();
            double maxScore = matches.stream().mapToDouble(EmbeddingMatch::score).max().orElse(0);
            AiRagService.RetrievalTiming timing = aiRagService.getLastRetrievalTiming();
            String detail = "命中 " + matches.size() + " 段 · 最高相关 " + String.format("%.2f", maxScore);
            if (timing != null) {
                detail += " · 耗时 " + timing.totalMs() + "ms";
            }
            writer.writeActivity("retrieve", "检索完成", "done", detail);
        }

        try {
            streamDone.await(600, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        if (errorRef.get() != null && !writer.isCancelled()) {
            String errMsg = errorRef.get().getMessage();
            writer.writeError(errMsg != null ? errMsg : "生成失败");
        }

        long totalMs = System.currentTimeMillis() - start;
        log.info("请求完成: path=FAST, total_ms={}", totalMs);
        writer.writeDoneAndComplete("FAST", totalMs);
    }

    private void handleAgent(String message, String docUuid, String sessionId, Long docId,
                             String activityType, String contextHint, TutorMode mode, String sectionId,
                             SseEventWriter writer, BooleanSupplier isCancelled, SecurityContext sc, long start) {
        String docTitle = null;
        if (docId != null) {
            try {
                Document doc = documentService.getById(docId);
                if (doc != null) docTitle = doc.getTitle();
            } catch (Exception e) {
                log.debug("获取文档标题失败: {}", e.getMessage());
            }
        }

        Long userId = null;
        try { userId = SecurityUtils.getCurrentUserId(); } catch (Exception ignored) {}

        ToolContext ctx = ToolContext.ofDoc(userId, docId, docUuid, sessionId, mode);
        SecurityContextHolder.setContext(sc);
        long agentStart = System.currentTimeMillis();
        String answer = agentLoop.execute(ctx, message, docTitle, writer, isCancelled, sc);
        long agentMs = System.currentTimeMillis() - agentStart;

        // 持久化对话记录，保持多轮历史
        if (answer != null && sessionId != null && !sessionId.isBlank()) {
            try {
                String title = message.length() > 40 ? message.substring(0, 40) + "..." : message;
                conversationService.ensure(sessionId, userId, title, docId, docUuid);
                ChatHistory record = ChatHistory.builder()
                        .userId(userId).sessionId(sessionId)
                        .query(message).response(answer)
                        .retrievedDocuments(0).deleted(0)
                        .activityType(activityType)
                        .mode(mode != null ? mode.name() : null)
                        .sectionId(sectionId)
                        .build();
                chatHistoryMapper.insert(record);
            } catch (Exception e) {
                log.error("Agent 对话持久化失败: {}", e.getMessage());
            }
        }

        if (!writer.isCancelled()) {
            long totalMs = System.currentTimeMillis() - start;
            log.info("请求完成: path=AGENT, agent_ms={}, total_ms={}, answer_len={}",
                    agentMs, totalMs, answer != null ? answer.length() : 0);
            writer.writeDoneAndComplete("AGENT", totalMs);
        }
    }

    private void handleClarify(String runId, String message, Long docId, Long userId,
                               SseEventWriter writer, long start) {
        Map<String, Object> options = buildClarifyOptions(docId, userId);
        writer.writeToken("让我帮你明确一下：\n\n");
        writer.writePart("clarify", options);
        long latency = System.currentTimeMillis() - start;
        log.info("请求完成: path=CLARIFY, latency={}ms", latency);
        writer.writeDoneAndComplete("CLARIFY", latency);
    }

    // ═══════ 歧义检测（所有路径共享）═══��══

    private boolean isAmbiguous(String message) {
        if (message == null || message.isBlank()) return false;
        String trimmed = message.trim();
        if (trimmed.length() > 15) return false;
        if (trimmed.matches(".*\\d+.*")) return false;
        if (trimmed.contains("错题") || trimmed.contains("薄弱") || trimmed.contains("到期")
                || trimmed.contains("章节") || trimmed.contains("生成") || trimmed.contains("闪卡")
                || trimmed.contains("笔记") || trimmed.contains("测验")) return false;
        return AMBIGUOUS_PATTERNS.stream().anyMatch(trimmed::contains);
    }

    private Map<String, Object> buildClarifyOptions(Long docId, Long userId) {
        List<String> options = new ArrayList<>();
        try {
            if (userId != null && docId != null) {
                int due = flashcardMapper.countDueForDoc(userId, docId, LocalDateTime.now());
                if (due > 0) options.add("复习 " + due + " 张到期闪卡");
            }
            if (docId != null) {
                DocumentOutline outline = outlineService.getByDocId(docId);
                if (outline != null && outline.getOutlineJson() != null) {
                    Map<String, Object> data = objectMapper.readValue(
                            outline.getOutlineJson(), new TypeReference<Map<String, Object>>() {});
                    Object sectionsObj = data.get("sections");
                    if (sectionsObj instanceof List<?> sectionList && !sectionList.isEmpty()) {
                        if (sectionList.get(0) instanceof Map<?, ?> firstSec) {
                            Object title = firstSec.get("title");
                            String secName = title != null ? title.toString() : "当前章节";
                            if (secName.length() > 12) secName = secName.substring(0, 12) + "...";
                            options.add("按「" + secName + "」出题练习");
                            if (options.size() <= 2) options.add("按章节生成闪卡");
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("构建澄清选项失败: {}", e.getMessage());
        }
        if (options.size() < 2) { options.add("讲解核心概念"); options.add("生成考点笔记"); }
        if (options.size() < 4) options.add("生成测验题");
        List<String> finalOptions = options.subList(0, Math.min(4, options.size()));
        return new LinkedHashMap<>() {{
            put("question", "好的，你想怎么做？");
            put("options", finalOptions);
        }};
    }

    /** 引用来源序列化：批量补文档标题（一次 in 查询），标题查不到时由前端回退「来源 N」 */
    private List<Map<String, Object>> buildSources(List<EmbeddingMatch<TextSegment>> matches) {
        List<String> uuids = new java.util.ArrayList<>();
        for (EmbeddingMatch<TextSegment> m : matches) {
            String uuid = m != null && m.embedded() != null
                    ? m.embedded().metadata().getString("document_id") : null;
            if (uuid != null && !uuids.contains(uuid)) uuids.add(uuid);
        }
        Map<String, String> titles;
        try {
            titles = documentService.listTitlesByUuids(uuids);
        } catch (Exception e) {
            // 标题是增强信息：查询失败不拖垮 sources 帧，按无标题继续
            log.warn("引用标题批量查询失败，sources 将不带标题: {}", e.getMessage());
            titles = Map.of();
        }
        return CitationSources.fromMatches(matches, titles);
    }
}
