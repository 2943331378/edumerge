package com.edumerge.controller;

import com.edumerge.ai.tutor.PendingActionStore;
import com.edumerge.ai.tutor.SseEventWriter;
import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.ai.tutor.ToolRegistry;
import com.edumerge.ai.tutor.TutorRuntime;
import com.edumerge.dto.ChatStreamRequest;
import com.edumerge.enums.TutorMode;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@RestController
@RequestMapping("/chat/v2")
public class TutorChatController {

    private final TutorRuntime tutorRuntime;
    private final SessionService sessionService;
    private final DocumentService documentService;
    private final PendingActionStore pendingActionStore;
    private final ToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;
    private final ExecutorService asyncExecutor;

    @Autowired
    public TutorChatController(TutorRuntime tutorRuntime, SessionService sessionService,
                               DocumentService documentService, PendingActionStore pendingActionStore,
                               ToolRegistry toolRegistry, ObjectMapper objectMapper,
                               @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.tutorRuntime = tutorRuntime;
        this.sessionService = sessionService;
        this.documentService = documentService;
        this.pendingActionStore = pendingActionStore;
        this.toolRegistry = toolRegistry;
        this.objectMapper = objectMapper;
        this.asyncExecutor = asyncExecutor;
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatStreamRequest body, HttpServletResponse response) {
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
        final Long finalDocId = docId;

        String resolvedDocId = documentId;
        if (sessionIdStr != null && !sessionIdStr.isBlank()) {
            try {
                resolvedDocId = sessionService.resolveDocUuid(Long.parseLong(sessionIdStr));
            } catch (Exception e) {
                log.warn("sessionId 解析失败: {}", e.getMessage());
            }
        }
        final String finalDocUuid = resolvedDocId;

        if (message == null || message.isBlank()) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("消息不能为空"));
            return err;
        }

        SseEmitter emitter = new SseEmitter(600_000L);
        log.info("Tutor v2 流式请求: msgLen={}, mode={}", message.length(), mode);

        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onTimeout(() -> { cancelled.set(true); log.warn("Tutor SSE 超时 (600s)"); });
        emitter.onError(t -> { cancelled.set(true); log.warn("Tutor SSE 错误: {}", t.getMessage()); });
        emitter.onCompletion(() -> cancelled.set(true));

        SecurityContext securityContext = SecurityContextHolder.getContext();

        final String finalMessage = message;
        final String finalSessionId = sessionIdStr;
        final String finalActivityType = activityType;
        final String finalContextHint = contextHint;
        final TutorMode finalMode = mode;
        final String finalSectionId = sectionId;

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            SseEventWriter writer = new SseEventWriter(emitter, cancelled, objectMapper);
            try {
                tutorRuntime.handle(finalMessage, finalDocUuid, finalSessionId, finalDocId,
                        finalActivityType, finalContextHint, finalMode, finalSectionId,
                        writer, cancelled, securityContext);
            } catch (Exception e) {
                log.error("Tutor v2 异常: {}", e.getMessage(), e);
                if (!writer.isCancelled()) {
                    writer.writeError("系统异常: " + (e.getMessage() != null ? e.getMessage() : "未知错误"));
                    writer.writeDoneAndComplete("ERROR", 0);
                }
            }
        }, asyncExecutor);

        return emitter;
    }

    @PostMapping(value = "/actions/confirm", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter confirmAction(@RequestBody Map<String, String> body, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");

        String actionId = body.get("actionId");
        if (actionId == null || actionId.isBlank()) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("缺少 actionId"));
            return err;
        }

        PendingActionStore.PendingAction action = pendingActionStore.consume(actionId);
        if (action == null) {
            SseEmitter emitter = new SseEmitter(30_000L);
            try {
                emitter.send(SseEmitter.event().data(Map.of("error", "操作已过期，请重新发起")));
                emitter.send(SseEmitter.event().data("[DONE]"));
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            }
            return emitter;
        }

        Long currentUserId = SecurityUtils.getCurrentUserId();
        if (!currentUserId.equals(action.userId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权执行此操作");
        }

        SseEmitter emitter = new SseEmitter(600_000L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(t -> cancelled.set(true));
        emitter.onCompletion(() -> cancelled.set(true));

        SecurityContext sc = SecurityContextHolder.getContext();

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(sc);
            SseEventWriter writer = new SseEventWriter(emitter, cancelled, objectMapper);
            long start = System.currentTimeMillis();
            try {
                String displayName = toolRegistry.displayName(action.toolName());
                writer.writeActivity("tool", displayName, "running", null);

                ToolContext ctx = new ToolContext(action.userId(), action.docId(),
                        action.docUuid(), action.sessionId(), TutorMode.EXPLAIN);
                String argsJson = objectMapper.writeValueAsString(action.args());
                String result = toolRegistry.execute(action.toolName(), argsJson, ctx);

                writer.writeActivity("tool", displayName, "done", null);

                if (result.contains("\"error\"")) {
                    writer.writeError(result);
                } else {
                    writer.writePart("action_result", Map.of(
                            "toolName", action.toolName(),
                            "result", result
                    ));
                }
                writer.writeDoneAndComplete("AGENT", System.currentTimeMillis() - start);
            } catch (Exception e) {
                log.error("确认执行失败: {}", e.getMessage(), e);
                if (!writer.isCancelled()) {
                    writer.writeError("执行失败: " + e.getMessage());
                    writer.writeDoneAndComplete("ERROR", System.currentTimeMillis() - start);
                }
            }
        }, asyncExecutor);

        return emitter;
    }
}
