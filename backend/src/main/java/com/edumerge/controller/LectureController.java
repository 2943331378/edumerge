package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.entity.Lecture;
import com.edumerge.service.LectureService;
import com.edumerge.security.SecurityUtils;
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
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 讲解文稿接口：draft 路线 → 确认后 SSE 生成场景 → CRUD/编辑/导出。
 */
@Slf4j
@RestController
@RequestMapping("/lectures")
public class LectureController {

    private final LectureService lectureService;
    private final ExecutorService asyncExecutor;

    @Autowired
    public LectureController(LectureService lectureService,
                             @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.lectureService = lectureService;
        this.asyncExecutor = asyncExecutor;
    }

    @PostMapping("/draft")
    public Result<Map<String, Object>> draft(@RequestBody Map<String, Object> body) {
        Long docId = longValue(body.get("docId"));
        if (docId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "docId 不能为空");
        Lecture lecture = lectureService.createDraft(
                docId,
                stringValue(body.get("title")),
                stringListValue(body.get("sectionIds")),
                stringValue(body.get("rangeLabel")),
                stringValue(body.get("sectionContext")),
                intValue(body.get("startChunk")),
                intValue(body.get("endChunk")),
                intValue(body.get("targetMinutes")),
                stringValue(body.get("tone")),
                stringValue(body.get("examTrack")));
        return Result.success(lectureService.getDetail(lecture.getId()));
    }

    @GetMapping("/list")
    public Result<List<Lecture>> list(@RequestParam Long docId) {
        return Result.success(lectureService.listByDocId(docId));
    }

    @GetMapping("/{lectureId}")
    public Result<Map<String, Object>> detail(@PathVariable Long lectureId) {
        return Result.success(lectureService.getDetail(lectureId));
    }

    @GetMapping("/quota")
    public Result<Map<String, Object>> quota() {
        return Result.success(lectureService.getQuota(SecurityUtils.getCurrentUserId()));
    }

    @PutMapping("/{lectureId}")
    public Result<Void> rename(@PathVariable Long lectureId, @RequestBody Map<String, Object> body) {
        lectureService.rename(lectureId, stringValue(body.get("title")));
        return Result.success(null);
    }

    @DeleteMapping("/{lectureId}")
    public Result<Void> delete(@PathVariable Long lectureId) {
        lectureService.delete(lectureId);
        return Result.success(null);
    }

    @PutMapping("/{lectureId}/scene/{sceneNo}")
    public Result<Map<String, Object>> updateScene(@PathVariable Long lectureId,
                                                   @PathVariable int sceneNo,
                                                   @RequestBody Map<String, Object> body) {
        return Result.success(lectureService.updateScene(lectureId, sceneNo, body));
    }

    @PostMapping("/{lectureId}/scene/{sceneNo}/regenerate")
    public Result<Map<String, Object>> regenerateScene(@PathVariable Long lectureId,
                                                       @PathVariable int sceneNo) {
        return Result.success(lectureService.regenerateScene(lectureId, sceneNo));
    }

    @GetMapping(value = "/{lectureId}/export/markdown", produces = MediaType.TEXT_PLAIN_VALUE)
    public String exportMarkdown(@PathVariable Long lectureId) {
        return lectureService.exportMarkdown(lectureId);
    }

    /**
     * 确认路线后流式生成场景：scene_start/scene_done/scene_failed/done。
     */
    @PostMapping(value = "/{lectureId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable Long lectureId, HttpServletResponse response) {
        lectureService.verifyOwnership(lectureId);
        Lecture lecture = lectureService.getById(lectureId);
        if (!lectureService.tryBeginGeneration(lecture.getDocId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该文档已有讲解文稿正在生成，请稍后再试");
        }
        if (!lectureService.tryConsumeGenerationQuota(SecurityUtils.getCurrentUserId())) {
            lectureService.endGeneration(lecture.getDocId());
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "今日讲解文稿生成次数已达上限");
        }

        SseEmitter emitter = new SseEmitter(1_800_000L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicBoolean completed = new AtomicBoolean(false);
        Object emitterLock = new Object();
        SecurityContext securityContext = SecurityContextHolder.getContext();
        startHeartbeat(emitter, emitterLock, cancelled, completed, response);

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            try {
                Lecture result = lectureService.generateStreaming(lectureId, evt -> {
                    if (cancelled.get()) {
                        throw new RuntimeException("client disconnected, abort lecture generation");
                    }
                    Map<String, Object> payload = new java.util.LinkedHashMap<>();
                    payload.put("type", "scene");
                    payload.put("no", evt.sceneNo());
                    payload.put("title", evt.title());
                    payload.put("status", evt.status());
                    payload.put("error", evt.error() != null ? evt.error() : "");
                    payload.put("scene", evt.scene());
                    emit(emitter, emitterLock, cancelled, response, payload);
                });

                if (!cancelled.get()) {
                    List<Integer> failedScenes = new ArrayList<>();
                    if (result.getStatus() != null
                            && (LectureService.STATUS_PARTIAL.equals(result.getStatus())
                            || LectureService.STATUS_FAILED.equals(result.getStatus()))) {
                        Map<String, Object> detail = lectureService.getDetail(lectureId);
                        @SuppressWarnings("unchecked")
                        List<Map<String, Object>> scenes = (List<Map<String, Object>>) detail.getOrDefault("scenes", List.of());
                        for (Map<String, Object> scene : scenes) {
                            if (LectureService.SCENE_STATUS_FAILED.equals(scene.get("status"))) {
                                failedScenes.add(((Number) scene.get("sceneNo")).intValue());
                            }
                        }
                    }
                    Map<String, Object> done = Map.of(
                            "type", "done",
                            "lectureId", lectureId,
                            "status", result.getStatus(),
                            "totalScenes", result.getTotalScenes() != null ? result.getTotalScenes() : 0,
                            "failedScenes", failedScenes);
                    emit(emitter, emitterLock, cancelled, response, done);
                }
            } catch (Exception e) {
                log.error("讲解文稿流式生成异常: lectureId={}, error={}", lectureId, e.getMessage(), e);
                if (!cancelled.get()) {
                    emit(emitter, emitterLock, cancelled, response, Map.of("type", "error", "message", "生成失败，请稍后重试"));
                }
            } finally {
                if (lectureId != null) {
                    try { lectureService.finalizeInterrupted(lectureId); } catch (Exception ignored) {}
                }
                sendDoneAndComplete(emitter, emitterLock, response, completed);
            }
        }, asyncExecutor).whenComplete((v, ex) -> {
            if (ex != null) log.error("讲解文稿异步任务异常: lectureId={}", lectureId, ex);
            lectureService.endGeneration(lecture.getDocId());
            sendDoneAndComplete(emitter, emitterLock, response, completed);
        });

        return emitter;
    }

    private void emit(SseEmitter emitter, Object lock, AtomicBoolean cancelled,
                      HttpServletResponse response, Object data) {
        try {
            synchronized (lock) {
                emitter.send(SseEmitter.event().data(data));
                if (response != null) response.flushBuffer();
            }
        } catch (IOException e) {
            cancelled.set(true);
        }
    }

    private void startHeartbeat(SseEmitter emitter, Object lock, AtomicBoolean cancelled,
                                AtomicBoolean completed, HttpServletResponse response) {
        CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS, asyncExecutor).execute(() -> {
            if (cancelled.get() || completed.get()) return;
            try {
                synchronized (lock) {
                    if (!completed.get()) {
                        emitter.send(SseEmitter.event().comment("heartbeat"));
                        if (response != null) response.flushBuffer();
                    }
                }
            } catch (Exception ignored) {
            }
            startHeartbeat(emitter, lock, cancelled, completed, response);
        });
    }

    private void sendDoneAndComplete(SseEmitter emitter, Object lock,
                                     HttpServletResponse response, AtomicBoolean guard) {
        if (!guard.compareAndSet(false, true)) return;
        try {
            synchronized (lock) {
                emitter.send(SseEmitter.event().data("[DONE]"));
                if (response != null) response.flushBuffer();
            }
        } catch (Exception ignored) {
        }
        try { Thread.sleep(200); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try { emitter.complete(); } catch (Exception ignored) {}
    }

    private Long longValue(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private Integer intValue(Object value) {
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private String stringValue(Object value) {
        return value instanceof String s ? s : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> stringListValue(Object value) {
        if (!(value instanceof List<?> list)) return null;
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) result.add(s.trim());
        }
        return result.isEmpty() ? null : result;
    }
}
