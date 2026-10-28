package com.edumerge.controller;

import com.edumerge.common.util.ErrorMessages;
import com.edumerge.ai.tutor.PendingActionStore;
import com.edumerge.ai.tutor.SseEventWriter;
import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.ai.tutor.ToolRegistry;
import com.edumerge.ai.tutor.TutorRuntime;
import com.edumerge.dto.ChatStreamRequest;
import com.edumerge.dto.ConfirmActionRequest;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.Quiz;
import com.edumerge.enums.TutorMode;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.DocumentService;
import com.edumerge.service.FlashcardService;
import com.edumerge.service.QuizService;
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
import com.edumerge.web.sse.SseStream;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

@Slf4j
@RestController
@RequestMapping("/chat/v2")
public class TutorChatController {

    private final TutorRuntime tutorRuntime;
    private final SessionService sessionService;
    private final DocumentService documentService;
    private final PendingActionStore pendingActionStore;
    private final ToolRegistry toolRegistry;
    private final QuizService quizService;
    private final FlashcardService flashcardService;
    private final com.edumerge.service.SubjectService subjectService;
    private final ObjectMapper objectMapper;
    private final ExecutorService asyncExecutor;

    @Autowired
    public TutorChatController(TutorRuntime tutorRuntime, SessionService sessionService,
                               DocumentService documentService, PendingActionStore pendingActionStore,
                               ToolRegistry toolRegistry, QuizService quizService,
                               FlashcardService flashcardService,
                               com.edumerge.service.SubjectService subjectService,
                               ObjectMapper objectMapper,
                               @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.tutorRuntime = tutorRuntime;
        this.sessionService = sessionService;
        this.documentService = documentService;
        this.pendingActionStore = pendingActionStore;
        this.toolRegistry = toolRegistry;
        this.quizService = quizService;
        this.flashcardService = flashcardService;
        this.subjectService = subjectService;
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
        boolean resolvedFromSession = false;
        if (sessionIdStr != null && !sessionIdStr.isBlank()) {
            try {
                // resolveDocUuid 内部已校验会话归属（含 403）；只吞格式错误，授权异常必须抛出
                resolvedDocId = sessionService.resolveDocUuid(Long.parseLong(sessionIdStr));
                resolvedFromSession = true;
            } catch (NumberFormatException e) {
                log.warn("sessionId 格式非法: {}", sessionIdStr);
            }
        }
        // UUID 直传路径此前无归属校验（UUID 不可枚举不构成授权），与 docId/session/subject 路径对齐
        if (!resolvedFromSession && resolvedDocId != null && !resolvedDocId.isBlank()) {
            documentService.verifyOwnershipByUuid(resolvedDocId);
        }
        final String finalDocUuid = resolvedDocId;

        if (message == null || message.isBlank()) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("消息不能为空"));
            return err;
        }

        log.info("Tutor v2 流式请求: msgLen={}, mode={}", message.length(), mode);
        SseStream stream = SseStream.open(600_000L, response);

        SecurityContext securityContext = SecurityContextHolder.getContext();

        final String finalMessage = message;
        final String finalSessionId = sessionIdStr;
        final String finalActivityType = activityType;
        final String finalContextHint = contextHint;
        final TutorMode finalMode = mode;
        final String finalSectionId = sectionId;

        // 学科空间对话：检索/工具作用域 = 学科全部文档
        Long subjectId = body.getSubjectId();
        List<String> subjectDocUuids = null;
        if (subjectId != null) {
            subjectService.verifyOwnership(subjectId);
            subjectDocUuids = subjectService.listDocumentUuids(subjectId);
            if (subjectDocUuids.isEmpty()) {
                SseEmitter err = new SseEmitter();
                err.completeWithError(new IllegalStateException("该学科下暂无可用文档"));
                return err;
            }
        }
        final List<String> finalSubjectUuids = subjectDocUuids;
        final Long finalSubjectId = subjectId;

        // 范围检查：无文档 UUID 也无学科范围时同步拒绝（400），不得进入检索流程。
        // 历史上此场景会落入无过滤的全库检索（scopeKey="global"），属跨用户越权读取面。
        // 注意 blank（空串）与 null 同样无效，必须一并拦截。用 ResponseStatusException
        // 与下方授权 403 同机制（内建解析器保证状态码；advice 在生产环境补 Result 载荷）。
        if (finalSubjectUuids == null && (finalDocUuid == null || finalDocUuid.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请先选择文档或学科后再开始对话");
        }

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            SseEventWriter writer = new SseEventWriter(stream);
            try {
                if (finalSubjectUuids != null) {
                    tutorRuntime.handleSubject(finalMessage, finalSubjectId, finalSubjectUuids,
                            finalSessionId, finalActivityType, finalContextHint, finalMode,
                            writer, stream::isCancelled, securityContext, subjectService);
                } else {
                    tutorRuntime.handle(finalMessage, finalDocUuid, finalSessionId, finalDocId,
                            finalActivityType, finalContextHint, finalMode, finalSectionId,
                            writer, stream::isCancelled, securityContext);
                }
            } catch (Exception e) {
                log.error("Tutor v2 异常: {}", e.getMessage(), e);
                if (!writer.isCancelled()) {
                    writer.writeError(ErrorMessages.internal());
                    writer.writeDoneAndComplete("ERROR", 0);
                }
            }
        }, asyncExecutor);

        return stream.emitter();
    }

    @PostMapping(value = "/actions/confirm", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter confirmAction(@RequestBody ConfirmActionRequest body, HttpServletResponse response) {
        String actionId = body.getActionId();
        if (actionId == null || actionId.isBlank()) {
            SseEmitter err = new SseEmitter();
            err.completeWithError(new IllegalArgumentException("缺少 actionId"));
            return err;
        }

        PendingActionStore.PendingAction action = pendingActionStore.consume(actionId);
        if (action == null) {
            SseStream expiredStream = SseStream.open(30_000L, response);
            CompletableFuture.runAsync(() -> {
                expiredStream.send(Map.of("error", "操作已过期，请重新发起"));
                expiredStream.done();
            }, asyncExecutor);
            return expiredStream.emitter();
        }

        Long currentUserId = SecurityUtils.getCurrentUserId();
        if (!currentUserId.equals(action.userId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权执行此操作");
        }

        SseStream confirmStream = SseStream.open(600_000L, response);

        SecurityContext sc = SecurityContextHolder.getContext();

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(sc);
            SseEventWriter writer = new SseEventWriter(confirmStream);
            long start = System.currentTimeMillis();
            try {
                String displayName = toolRegistry.displayName(action.toolName());
                writer.writeActivity("tool", displayName, "running", null);

                ToolContext ctx = ToolContext.ofDoc(action.userId(), action.docId(),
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
                    // DRILL 模式: 生成后直接发送题卡数据供前端内嵌答题
                    sendDrillIfApplicable(action, result, writer);
                }
                writer.writeDoneAndComplete("AGENT", System.currentTimeMillis() - start);
            } catch (Exception e) {
                log.error("确认执行失败: {}", e.getMessage(), e);
                if (!writer.isCancelled()) {
                    writer.writeError("执行失败，请稍后重试（错误编号：" + ErrorMessages.traceRef() + "）");
                    writer.writeDoneAndComplete("ERROR", System.currentTimeMillis() - start);
                }
            }
        }, asyncExecutor);

        return confirmStream.emitter();
    }

    /** 生成完成后发送 DRILL 内嵌答题数据 */
    private void sendDrillIfApplicable(PendingActionStore.PendingAction action,
                                        String resultJson, SseEventWriter writer) {
        try {
            Map<String, Object> result = objectMapper.readValue(resultJson, Map.class);
            if (result.containsKey("error")) return;

            if ("generate_quiz_for_section".equals(action.toolName())
                    && result.get("quizDeckId") instanceof Number deckId) {
                List<Quiz> quizzes = quizService.listByDeckId(deckId.longValue());
                if (!quizzes.isEmpty()) {
                    List<Map<String, Object>> drillItems = new ArrayList<>();
                    for (Quiz q : quizzes) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", q.getId());
                        item.put("question", q.getQuestion());
                        item.put("options", safelyParseArray(q.getOptions()));
                        item.put("quizType", q.getQuizType() != null ? q.getQuizType() : "MCQ");
                        drillItems.add(item);
                    }
                    writer.writePart("drill", Map.of("type", "quiz", "items", drillItems));
                }
            } else if ("generate_cards_for_section".equals(action.toolName())
                    && result.get("cardDeckId") instanceof Number deckId) {
                List<Flashcard> cards = flashcardService.listByDeckId(deckId.longValue());
                if (!cards.isEmpty()) {
                    List<Map<String, Object>> drillItems = new ArrayList<>();
                    for (Flashcard c : cards) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", c.getId());
                        item.put("question", c.getQuestion());
                        item.put("answer", c.getAnswer());
                        item.put("explanation", c.getExplanation() != null ? c.getExplanation() : "");
                        drillItems.add(item);
                    }
                    writer.writePart("drill", Map.of("type", "flashcard", "items", drillItems));
                }
            }
        } catch (Exception e) {
            log.warn("发送 drill 数据失败: {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Object safelyParseArray(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, List.class);
        } catch (Exception e) {
            return List.of(json);
        }
    }
}
