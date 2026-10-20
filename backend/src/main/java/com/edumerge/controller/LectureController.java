package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.LectureDraftRequest;
import com.edumerge.dto.LectureSceneUpdateRequest;
import com.edumerge.dto.RenameLectureRequest;
import com.edumerge.entity.Lecture;
import com.edumerge.service.LectureService;
import com.edumerge.security.SecurityUtils;
import jakarta.validation.Valid;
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
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 讲解文稿接口：draft 路线 → 确认后 SSE 生成场景 → CRUD/编辑/导出。
 */
@Slf4j
@RestController
@RequestMapping("/lectures")
public class LectureController {

    /** SSE 心跳间隔：远小于 nginx 默认 60s 空闲超时 */
    private static final long HEARTBEAT_INTERVAL_MS = 15_000L;

    private final LectureService lectureService;
    private final com.edumerge.quota.QuotaService quotaService;
    private final ExecutorService asyncExecutor;

    @Autowired
    public LectureController(LectureService lectureService,
                             com.edumerge.quota.QuotaService quotaService,
                             @Qualifier("asyncExecutor") ExecutorService asyncExecutor) {
        this.lectureService = lectureService;
        this.quotaService = quotaService;
        this.asyncExecutor = asyncExecutor;
    }

    @PostMapping("/draft")
    public Result<Map<String, Object>> draft(@Valid @RequestBody LectureDraftRequest req) {
        Long docId = req.getDocId();
        Lecture lecture = lectureService.createDraft(
                docId,
                req.getTitle(),
                req.getSectionIds(),
                req.getRangeLabel(),
                req.getSectionContext(),
                req.getStartChunk(),
                req.getEndChunk(),
                req.getTargetMinutes(),
                req.getTone(),
                req.getExamTrack());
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

    /**
     * 今日额度（兼容旧路径）。
     *
     * <p>v1 返回的是「今日还可生成几次讲解」，现在配额已统一为全局 credits：
     * 本接口返回的是**整站共享的今日额度**，讲解按权重（默认 40）从同一池子扣。
     * 新代码请用 {@code GET /quota/me}。
     */
    @GetMapping("/quota")
    public Result<Map<String, Object>> quota() {
        com.edumerge.quota.QuotaResult q =
                quotaService.peek(SecurityUtils.getCurrentUserId());
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("limit", q.limit());
        data.put("used", q.used());
        data.put("remaining", q.remaining());
        data.put("resetAt", q.resetAt() == null ? null : q.resetAt().toString());
        return Result.success(data);
    }

    @PutMapping("/{lectureId}")
    public Result<Void> rename(@PathVariable Long lectureId, @RequestBody RenameLectureRequest req) {
        lectureService.rename(lectureId, req.getTitle());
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
                                                   @RequestBody LectureSceneUpdateRequest req) {
        return Result.success(lectureService.updateScene(lectureId, sceneNo, req));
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
        // 配额已在 RateLimitFilter 按 LECTURE_GEN 权重统一扣减（402/40201），此处不再重复扣

        // 逐帧 flush + 心跳：讲解文稿单场景生成耗时长，需要即时可见并防止代理空闲断连
        SseStream stream = SseStream.open(1_800_000L, response, true);
        SecurityContext securityContext = SecurityContextHolder.getContext();
        stream.startHeartbeat(asyncExecutor, HEARTBEAT_INTERVAL_MS);

        CompletableFuture.runAsync(() -> {
            SecurityContextHolder.setContext(securityContext);
            try {
                Lecture result = lectureService.generateStreaming(lectureId, evt -> {
                    if (stream.isCancelled()) {
                        throw new RuntimeException("client disconnected, abort lecture generation");
                    }
                    Map<String, Object> payload = new java.util.LinkedHashMap<>();
                    payload.put("type", "scene");
                    payload.put("no", evt.sceneNo());
                    payload.put("title", evt.title());
                    payload.put("status", evt.status());
                    payload.put("error", evt.error() != null ? evt.error() : "");
                    payload.put("scene", evt.scene());
                    stream.send(payload);
                });

                if (!stream.isCancelled()) {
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
                    stream.send(done);
                }
            } catch (Exception e) {
                log.error("讲解文稿流式生成异常: lectureId={}, error={}", lectureId, e.getMessage(), e);
                if (!stream.isCancelled()) {
                    stream.send(Map.of("type", "error", "message", "生成失败，请稍后重试"));
                }
            } finally {
                if (lectureId != null) {
                    try { lectureService.finalizeInterrupted(lectureId); } catch (Exception ignored) {}
                }
                stream.done();
            }
        }, asyncExecutor).whenComplete((v, ex) -> {
            if (ex != null) log.error("讲解文稿异步任务异常: lectureId={}", lectureId, ex);
            lectureService.endGeneration(lecture.getDocId());
            stream.done();
        });

        return stream.emitter();
    }




}
