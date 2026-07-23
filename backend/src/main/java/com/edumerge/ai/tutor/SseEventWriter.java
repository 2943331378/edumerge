package com.edumerge.ai.tutor;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
public class SseEventWriter {

    private final SseEmitter emitter;
    private final AtomicBoolean cancelled;
    private final ObjectMapper objectMapper;

    public SseEventWriter(SseEmitter emitter, AtomicBoolean cancelled, ObjectMapper objectMapper) {
        this.emitter = emitter;
        this.cancelled = cancelled;
        this.objectMapper = objectMapper;
    }

    public void writeToken(String text) {
        send(Map.of("token", text));
    }

    public void writeActivity(String kind, String title, String status, String detail) {
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("kind", kind);
        activity.put("title", title);
        activity.put("status", status);
        if (detail != null) activity.put("detail", detail);
        send(Map.of("activity", activity));
    }

    public void writeSources(List<Map<String, Object>> sources) {
        send(Map.of("sources", sources));
    }

    public void writePart(String type, Object data) {
        Map<String, Object> part = new LinkedHashMap<>();
        part.put("type", type);
        part.put("data", data);
        send(Map.of("part", part));
    }

    public void writeError(String message) {
        send(Map.of("error", message));
    }

    public void writeDoneAndComplete(String path, long latencyMs) {
        send(Map.of("done", Map.of("path", path, "latencyMs", latencyMs)));
        try {
            emitter.send(SseEmitter.event().data("[DONE]"));
        } catch (Exception e) {
            log.debug("SSE [DONE] 推送失败: {}", e.getMessage());
        }
        try { Thread.sleep(200); } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try { emitter.complete(); } catch (Exception e) {
            log.debug("SSE complete 失败: {}", e.getMessage());
        }
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    private void send(Object data) {
        if (cancelled.get()) return;
        try {
            emitter.send(SseEmitter.event().data(data));
        } catch (IOException e) {
            cancelled.set(true);
            log.debug("SSE emit 失败, 标记取消: {}", e.getMessage());
        }
    }
}
