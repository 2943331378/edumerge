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

public class GetWeaknessTool implements TutorTool {

    private final QuizService quizService;
    private final ObjectMapper objectMapper;

    public GetWeaknessTool(QuizService quizService, ObjectMapper objectMapper) {
        this.quizService = quizService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("get_weakness")
                .description("获取用户当前资料范围（文档或学科）内正确率最低的薄弱知识点")
                .parameters(JsonObjectSchema.builder().build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) {
            // 学科模式：跨文档薄弱点聚合
            try {
                List<Map<String, Object>> weaknesses = quizService.getWeaknessBySubject(ctx.subjectId());
                if (weaknesses.isEmpty()) {
                    return "{\"weaknesses\":[],\"message\":\"暂无练习数据，无法分析薄弱点\"}";
                }
                List<Map<String, Object>> result = new ArrayList<>();
                int limit = Math.min(5, weaknesses.size());
                for (int i = 0; i < limit; i++) {
                    Map<String, Object> w = weaknesses.get(i);
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("deckId", w.get("deckId"));
                    entry.put("deckName", "知识单元 #" + w.get("deckId"));
                    entry.put("accuracyRate", w.get("accuracyRate"));
                    entry.put("totalAttempts", w.getOrDefault("totalQuestions", 0));
                    result.add(entry);
                }
                return objectMapper.writeValueAsString(Map.of("weaknesses", result));
            } catch (Exception e) {
                return "{\"error\":\"获取薄弱点失败: " + e.getMessage() + "\"}";
            }
        }
        if (ctx.docId() == null) return "{\"error\":\"未指定文档\"}";
        try {
            List<Map<String, Object>> weaknesses = quizService.getWeakness(ctx.docId());
            if (weaknesses.isEmpty()) {
                return "{\"weaknesses\":[],\"message\":\"暂无练习数据，无法分析薄弱点\"}";
            }
            List<Map<String, Object>> result = new ArrayList<>();
            int limit = Math.min(5, weaknesses.size());
            for (int i = 0; i < limit; i++) {
                Map<String, Object> w = weaknesses.get(i);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("deckId", w.get("deckId"));
                entry.put("deckName", w.getOrDefault("deckName", "知识单元 #" + w.get("deckId")));
                entry.put("accuracyRate", w.get("accuracyRate"));
                entry.put("totalAttempts", w.getOrDefault("totalAttempts", 0));
                result.add(entry);
            }
            return objectMapper.writeValueAsString(Map.of("weaknesses", result));
        } catch (Exception e) {
            return "{\"error\":\"获取薄弱点失败: " + e.getMessage() + "\"}";
        }
    }
}
