package com.edumerge.ai.tutor;


import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.edumerge.web.sse.SseStream;

public class SseEventWriter {

    private final SseStream stream;

    public SseEventWriter(SseStream stream) {
        this.stream = stream;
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
        stream.done();
    }

    public boolean isCancelled() {
        return stream.isCancelled();
    }

    private void send(Object data) {
        stream.send(data);
    }
}
