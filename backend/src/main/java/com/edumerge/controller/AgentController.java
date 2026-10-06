package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.AgentPlanRequest;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.AgentService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/agent")
public class AgentController {

    @Autowired
    private AgentService agentService;

    /** 触发 Agent 诊断 — SSE 流式返回进度 */
    @PostMapping(value = "/plan", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter plan(@RequestBody AgentPlanRequest req,
                           HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");

        Long userId = SecurityUtils.getCurrentUserId();
        String trigger = req.getTrigger() != null ? req.getTrigger() : "manual";

        SseEmitter emitter = new SseEmitter(300_000L);
        var cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        var done = new java.util.concurrent.atomic.AtomicBoolean(false);

        emitter.onTimeout(() -> { cancelled.set(true); log.warn("Agent SSE 超时"); });
        emitter.onError(e -> { cancelled.set(true); log.warn("Agent SSE 错误: {}", e.getMessage()); });
        emitter.onCompletion(() -> cancelled.set(true));

        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                emit(emitter, cancelled,
                        Map.of("event", "progress", "step", "DIAGNOSE", "message", "正在分析最近测验结果..."));

                var runState = agentService.triggerDiagnose(userId, trigger);

                if (runState == null) {
                    emit(emitter, cancelled,
                            Map.of("event", "error", "code", 1001, "message", "无最近测验数据，无法诊断"));
                } else {
                    emit(emitter, cancelled,
                            Map.of("event", "done", "runId", runState.getRunId(), "status", runState.getStatus()));
                }
            } catch (Exception e) {
                log.error("Agent run 异常: {}", e.getMessage(), e);
                emit(emitter, cancelled,
                        Map.of("event", "error", "code", 5000, "message", "系统异常: " + e.getMessage()));
            } finally {
                sendDoneAndComplete(emitter, response, done);
            }
        });

        return emitter;
    }

    /** 获取最新推荐 — 同步 JSON */
    @GetMapping("/recommendations")
    public Result<java.util.List<Map<String, Object>>> getRecommendations() {
        Long userId = SecurityUtils.getCurrentUserId();
        var recs = agentService.getRecommendations(userId);
        return Result.success(recs);
    }

    private void emit(SseEmitter emitter, java.util.concurrent.atomic.AtomicBoolean cancelled, Object data) {
        try {
            emitter.send(SseEmitter.event().data(data));
        } catch (Exception e) {
            cancelled.set(true);
            log.debug("Agent SSE emit 失败: {}", e.getMessage());
        }
    }

    private void sendDoneAndComplete(SseEmitter emitter, HttpServletResponse response,
                                     java.util.concurrent.atomic.AtomicBoolean doneGuard) {
        if (!doneGuard.compareAndSet(false, true)) return;
        try { emitter.send(SseEmitter.event().data("[DONE]")); } catch (Exception ignored) {}
        try { response.flushBuffer(); } catch (Exception ignored) {}
        try { Thread.sleep(200); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try { emitter.complete(); } catch (Exception ignored) {}
    }
}
