package com.edumerge.controller;

import com.edumerge.ai.AiRagService;
import com.edumerge.dto.ChatContextResponse;
import com.edumerge.dto.ChatStreamRequest;
import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.enums.TutorMode;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.DocumentOutlineService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.QuizService;
import com.edumerge.service.SessionService;
import com.edumerge.common.result.Result;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.store.embedding.EmbeddingMatch;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@RestController
@RequestMapping("/chat")
public class LearningChatController {

    private final AiRagService aiRagService;
    private final SessionService sessionService;
    private final DocumentService documentService;
    private final QuizService quizService;
    private final DocumentOutlineService outlineService;
    private final FlashcardMapper flashcardMapper;
    private final ObjectMapper objectMapper;
    private final ExecutorService asyncExecutor;

    @Autowired
    public LearningChatController(AiRagService aiRagService, SessionService sessionService,
                                  DocumentService documentService, QuizService quizService,
                                  DocumentOutlineService outlineService, FlashcardMapper flashcardMapper,
                                  ObjectMapper objectMapper,
                                  @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.aiRagService = aiRagService;
        this.sessionService = sessionService;
        this.documentService = documentService;
        this.quizService = quizService;
        this.outlineService = outlineService;
        this.flashcardMapper = flashcardMapper;
        this.objectMapper = objectMapper;
        this.asyncExecutor = asyncExecutor;
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatStreamRequest body,
                              HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");

        String message = body.getMessage();
        String documentId = body.getDocumentId();
        String sessionIdStr = body.getSessionId();
        String docIdStr = body.getDocId();
        String activityType = body.getActivityType();
        String contextHint = body.getContextHint();
        TutorMode mode = TutorMode.from(body.getMode());
        String sectionId = body.getSectionId();

        Long docId = null;
        if (docIdStr != null && !docIdStr.isBlank()) {
            try { docId = Long.parseLong(docIdStr); } catch (NumberFormatException ignored) {}
        }
        if (docId != null) documentService.verifyOwnership(docId);
        final Long finalDocId2 = docId;

        String resolvedDocId = documentId;
        if (sessionIdStr != null && !sessionIdStr.isBlank()) {
            try {
                resolvedDocId = sessionService.resolveDocUuid(Long.parseLong(sessionIdStr));
            } catch (Exception e) {
                log.warn("sessionId 解析失败: {}", e.getMessage());
            }
        }
        final String finalDocId = resolvedDocId;
        final String finalSessionId = sessionIdStr;
        final String finalActivityType = activityType;
        final String finalContextHint = contextHint;
        final TutorMode finalMode = mode;
        final String finalSectionId = sectionId;

        if (message == null || message.isBlank()) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("消息不能为空"));
            return err;
        }

        SseEmitter emitter = new SseEmitter(600_000L);
        log.info("流式对话请求: msgLen={}, documentId='{}', mode={}", message.length(), finalDocId, mode);

        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicBoolean completed = new AtomicBoolean(false);
        emitter.onTimeout(() -> { cancelled.set(true); log.warn("SSE 超时 (600s)"); });
        emitter.onError(throwable -> { cancelled.set(true); log.warn("SSE 连接错误: {}", throwable.getMessage()); });
        emitter.onCompletion(() -> { cancelled.set(true); log.debug("SSE 连接关闭，标记取消"); });

        SecurityContext securityContext = SecurityContextHolder.getContext();

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            try {
                if (cancelled.get()) return;

                // Activity: 检索开始
                emit(emitter, cancelled, Map.of("activity", Map.of(
                        "kind", "retrieve", "title", "检索文档片段", "status", "running")));

                AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesRef = new AtomicReference<>(List.of());
                aiRagService.chatStream(message, finalDocId, finalSessionId,
                        finalDocId2, finalActivityType, finalContextHint,
                        new StreamingChatResponseHandler() {
                            @Override
                            public void onPartialResponse(String token) {
                                if (!cancelled.get()) emit(emitter, cancelled, Map.of("token", token));
                            }

                            @Override
                            public void onCompleteResponse(ChatResponse aiResponse) {
                                try {
                                    if (cancelled.get()) { sendDoneAndComplete(emitter, response, completed); return; }
                                    List<EmbeddingMatch<TextSegment>> streamedMatches = matchesRef.get();
                                    List<Map<String, Object>> sources = streamedMatches.stream()
                                            .map(m -> Map.<String, Object>of(
                                                    "index", streamedMatches.indexOf(m) + 1,
                                                    "content", m.embedded().text(),
                                                    "score", m.score()))
                                            .toList();
                                    emit(emitter, cancelled, Map.of("sources", sources));
                                    sendDoneAndComplete(emitter, response, completed);
                                } catch (Exception e) {
                                    log.error("SSE onComplete 异常: {}", e.getMessage(), e);
                                    sendDoneAndComplete(emitter, response, completed);
                                }
                            }

                            @Override
                            public void onError(Throwable error) {
                                try {
                                    log.error("流式生成错误: {}", error.getMessage(), error);
                                    if (cancelled.get()) { sendDoneAndComplete(emitter, response, completed); return; }
                                    emit(emitter, cancelled, Map.of("error", error.getMessage() != null ? error.getMessage() : "未知错误"));
                                    sendDoneAndComplete(emitter, response, completed);
                                } catch (Exception e) {
                                    log.error("SSE onError 异常: {}", e.getMessage(), e);
                                    sendDoneAndComplete(emitter, response, completed);
                                }
                            }
                        }, matchesRef, finalMode, finalSectionId);

                // Activity: 检索完成
                if (!cancelled.get()) {
                    List<EmbeddingMatch<TextSegment>> matches = matchesRef.get();
                    double maxScore = matches.stream().mapToDouble(EmbeddingMatch::score).max().orElse(0);
                    AiRagService.RetrievalTiming timing = aiRagService.getLastRetrievalTiming();
                    String detail = "命中 " + matches.size() + " 段 · 最高相关 " + String.format("%.2f", maxScore);
                    if (timing != null) {
                        detail += " · 耗时 " + timing.totalMs() + "ms";
                    }
                    emit(emitter, cancelled, Map.of("activity", Map.of(
                            "kind", "retrieve", "title", "检索完成", "status", "done",
                            "detail", detail)));
                }
            } catch (Exception e) {
                log.error("流式对话异常: {}", e.getMessage(), e);
                if (!cancelled.get()) {
                    emit(emitter, cancelled, Map.of("error", "系统异常: " + (e.getMessage() != null ? e.getMessage() : "未知错误")));
                }
                sendDoneAndComplete(emitter, response, completed);
            }
        }, asyncExecutor);

        return emitter;
    }

    @GetMapping("/v2/context")
    public Result<ChatContextResponse> getContext(@RequestParam Long docId) {
        documentService.verifyOwnership(docId);
        Long userId = SecurityUtils.getCurrentUserId();

        Document doc = documentService.getById(docId);
        String docName = doc != null ? doc.getTitle() : "未知文档";

        int dueCount = flashcardMapper.countDueForDoc(userId, docId, LocalDateTime.now());

        List<ChatContextResponse.WeaknessEntry> weaknesses = new ArrayList<>();
        try {
            List<Map<String, Object>> rawWeakness = quizService.getWeakness(docId);
            for (int i = 0; i < Math.min(3, rawWeakness.size()); i++) {
                Map<String, Object> w = rawWeakness.get(i);
                Object deckIdObj = w.get("deckId");
                long accuracy = w.get("accuracyRate") instanceof Number
                        ? ((Number) w.get("accuracyRate")).longValue() : 0;
                weaknesses.add(ChatContextResponse.WeaknessEntry.builder()
                        .deckName(deckIdObj != null ? "知识单元 #" + deckIdObj : "未知")
                        .accuracyRate(accuracy)
                        .build());
            }
        } catch (Exception e) {
            log.debug("获取薄弱点失败: {}", e.getMessage());
        }

        List<String> sections = new ArrayList<>();
        try {
            DocumentOutline outline = outlineService.getByDocId(docId);
            if (outline != null && outline.getOutlineJson() != null) {
                Map<String, Object> outlineData = objectMapper.readValue(outline.getOutlineJson(),
                        new TypeReference<Map<String, Object>>() {});
                Object sectionsObj = outlineData.get("sections");
                if (sectionsObj instanceof List<?> sectionList) {
                    for (Object s : sectionList) {
                        if (s instanceof Map<?, ?> sm) {
                            Object title = sm.get("title");
                            if (title != null) sections.add(title.toString());
                        }
                        if (sections.size() >= 8) break;
                    }
                }
            }
        } catch (Exception e) {
            log.debug("获取大纲章节失败: {}", e.getMessage());
        }

        return Result.success(ChatContextResponse.builder()
                .docName(docName)
                .dueCardsCount(dueCount)
                .topWeaknesses(weaknesses)
                .currentSections(sections)
                .build());
    }

    private void emit(SseEmitter emitter, AtomicBoolean cancelled, Object data) {
        try {
            emitter.send(SseEmitter.event().data(data));
        } catch (IOException e) {
            cancelled.set(true);
            log.debug("SSE emit 失败, 标记取消: {}", e.getMessage());
        }
    }

    private void sendDoneAndComplete(SseEmitter emitter, HttpServletResponse response, AtomicBoolean doneGuard) {
        if (!doneGuard.compareAndSet(false, true)) return;
        try {
            emitter.send(SseEmitter.event().data("[DONE]"));
        } catch (Exception e) {
            log.debug("SSE [DONE] 推送失败: {}", e.getMessage());
        }
        try {
            response.flushBuffer();
        } catch (Exception e) {
            log.debug("SSE flush 失败: {}", e.getMessage());
        }
        try { Thread.sleep(200); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("SSE delay interrupted");
        }
        try { emitter.complete(); } catch (Exception e) {
            log.debug("SSE complete 失败: {}", e.getMessage());
        }
    }
}
