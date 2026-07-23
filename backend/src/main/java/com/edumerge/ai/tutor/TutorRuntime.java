package com.edumerge.ai.tutor;

import com.edumerge.ai.AiRagService;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Document;
import com.edumerge.enums.TutorMode;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.ConversationService;
import com.edumerge.service.DocumentService;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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

    public TutorRuntime(IntentRouter intentRouter, AiRagService aiRagService,
                        TutorAgentLoop agentLoop, DocumentService documentService,
                        ChatHistoryMapper chatHistoryMapper, ConversationService conversationService) {
        this.intentRouter = intentRouter;
        this.aiRagService = aiRagService;
        this.agentLoop = agentLoop;
        this.documentService = documentService;
        this.chatHistoryMapper = chatHistoryMapper;
        this.conversationService = conversationService;
    }

    public void handle(String message, String docUuid, String sessionId, Long docId,
                       String activityType, String contextHint, TutorMode mode, String sectionId,
                       SseEventWriter writer, AtomicBoolean cancelled, SecurityContext securityContext) {
        long start = System.currentTimeMillis();
        IntentRouter.Intent intent = intentRouter.classify(message, docUuid, sectionId);
        log.info("TutorRuntime 路由: intent={}, msgLen={}", intent, message.length());

        switch (intent) {
            case FAST -> handleFast(message, docUuid, sessionId, docId, activityType,
                    contextHint, mode, sectionId, writer, cancelled, securityContext, start);
            case AGENT -> handleAgent(message, docUuid, sessionId, docId, activityType,
                    contextHint, mode, sectionId, writer, cancelled, securityContext, start);
            case CLARIFY -> handleClarify(writer, start);
        }
    }

    private void handleFast(String message, String docUuid, String sessionId, Long docId,
                            String activityType, String contextHint, TutorMode mode, String sectionId,
                            SseEventWriter writer, AtomicBoolean cancelled, SecurityContext sc, long start) {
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

        writer.writeDoneAndComplete("FAST", System.currentTimeMillis() - start);
    }

    private void handleAgent(String message, String docUuid, String sessionId, Long docId,
                             String activityType, String contextHint, TutorMode mode, String sectionId,
                             SseEventWriter writer, AtomicBoolean cancelled, SecurityContext sc, long start) {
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

        ToolContext ctx = new ToolContext(userId, docId, docUuid, sessionId, mode);
        SecurityContextHolder.setContext(sc);
        String answer = agentLoop.execute(ctx, message, docTitle, writer, cancelled, sc);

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
            writer.writeDoneAndComplete("AGENT", System.currentTimeMillis() - start);
        }
    }

    private void handleClarify(SseEventWriter writer, long start) {
        writer.writePart("clarify", Map.of(
                "question", "你想先从哪一块开始？",
                "options", List.of(
                        Map.of("id", "weak", "label", "从我的薄弱点开始"),
                        Map.of("id", "chapter", "label", "按大纲章节学习"),
                        Map.of("id", "due", "label", "先复习到期闪卡")
                )
        ));
        writer.writeDoneAndComplete("CLARIFY", System.currentTimeMillis() - start);
    }

    private List<Map<String, Object>> buildSources(List<EmbeddingMatch<TextSegment>> matches) {
        List<Map<String, Object>> sources = new ArrayList<>();
        for (int i = 0; i < matches.size(); i++) {
            EmbeddingMatch<TextSegment> m = matches.get(i);
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("index", i + 1);
            source.put("content", m.embedded().text());
            source.put("score", m.score());
            sources.add(source);
        }
        return sources;
    }
}
