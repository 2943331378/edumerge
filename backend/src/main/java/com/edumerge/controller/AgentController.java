package com.edumerge.controller;

import com.edumerge.common.util.ErrorMessages;
import com.edumerge.common.result.Result;
import com.edumerge.dto.AgentPlanRequest;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.AgentService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import com.edumerge.web.sse.SseStream;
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
        Long userId = SecurityUtils.getCurrentUserId();
        String trigger = req.getTrigger() != null ? req.getTrigger() : "manual";

        SseStream stream = SseStream.open(300_000L, response);

        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                stream.send(Map.of("event", "progress", "step", "DIAGNOSE", "message", "正在分析最近测验结果..."));

                var runState = agentService.triggerDiagnose(userId, trigger);

                if (runState == null) {
                    stream.send(Map.of("event", "error", "code", 1001, "message", "无最近测验数据，无法诊断"));
                } else {
                    stream.send(Map.of("event", "done", "runId", runState.getRunId(), "status", runState.getStatus()));
                }
            } catch (Exception e) {
                log.error("Agent run 异常: {}", e.getMessage(), e);
                stream.send(Map.of("event", "error", "code", 5000, "message", ErrorMessages.internal()));
            } finally {
                stream.done();
            }
        });

        return stream.emitter();
    }

    /** 获取最新推荐 — 同步 JSON */
    @GetMapping("/recommendations")
    public Result<java.util.List<Map<String, Object>>> getRecommendations() {
        Long userId = SecurityUtils.getCurrentUserId();
        var recs = agentService.getRecommendations(userId);
        return Result.success(recs);
    }


}
