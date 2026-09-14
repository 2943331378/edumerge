package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.service.QuizService;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GetErrorBookTool implements TutorTool {

    private final QuizService quizService;
    private final ObjectMapper objectMapper;

    public GetErrorBookTool(QuizService quizService, ObjectMapper objectMapper) {
        this.quizService = quizService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("get_error_book")
                .description("获取用户当前文档的错题本摘要，返回错误次数最多的题目")
                .parameters(JsonObjectSchema.builder().build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) {
            // 学科模式：跨文档错题聚合
            try {
                List<Map<String, Object>> errors = quizService.getErrorBookBySubject(ctx.subjectId());
                if (errors.isEmpty()) {
                    return "{\"errors\":[],\"message\":\"暂无错题记录\"}";
                }
                List<Map<String, Object>> result = new ArrayList<>();
                int limit = Math.min(5, errors.size());
                for (int i = 0; i < limit; i++) {
                    Map<String, Object> e = errors.get(i);
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("quizId", e.get("quizId"));
                    String question = String.valueOf(e.getOrDefault("question", ""));
                    entry.put("question", question.length() > 100 ? question.substring(0, 100) + "..." : question);
                    entry.put("errorCount", e.getOrDefault("errorCount", 0));
                    entry.put("lastErrorAt", e.get("lastErrorAt"));
                    result.add(entry);
                }
                return objectMapper.writeValueAsString(Map.of("errors", result, "total", errors.size()));
            } catch (Exception e) {
                return "{\"error\":\"获取错题本失败: " + e.getMessage() + "\"}";
            }
        }
        if (ctx.docId() == null) return "{\"error\":\"未指定文档\"}";
        try {
            List<Map<String, Object>> errors = quizService.getErrorBook(ctx.docId());
            if (errors.isEmpty()) {
                return "{\"errors\":[],\"message\":\"暂无错题记录\"}";
            }
            List<Map<String, Object>> result = new ArrayList<>();
            int limit = Math.min(5, errors.size());
            for (int i = 0; i < limit; i++) {
                Map<String, Object> e = errors.get(i);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("quizId", e.get("quizId"));
                String question = String.valueOf(e.getOrDefault("question", ""));
                entry.put("question", question.length() > 100 ? question.substring(0, 100) + "..." : question);
                entry.put("errorCount", e.getOrDefault("errorCount", 0));
                entry.put("lastErrorAt", e.get("lastErrorAt"));
                result.add(entry);
            }
            return objectMapper.writeValueAsString(Map.of("errors", result, "total", errors.size()));
        } catch (Exception e) {
            return "{\"error\":\"获取错题本失败: " + e.getMessage() + "\"}";
        }
    }
}
