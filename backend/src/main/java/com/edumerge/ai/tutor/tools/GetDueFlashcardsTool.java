package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.entity.Flashcard;
import com.edumerge.service.FlashcardService;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GetDueFlashcardsTool implements TutorTool {

    private final FlashcardService flashcardService;
    private final ObjectMapper objectMapper;

    public GetDueFlashcardsTool(FlashcardService flashcardService, ObjectMapper objectMapper) {
        this.flashcardService = flashcardService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("get_due_flashcards")
                .description("获取当前文档中到期需要复习的闪卡数量和前几张卡的正面内容")
                .parameters(JsonObjectSchema.builder().build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) {
            // 学科模式：学科内全部文档的到期闪卡
            try {
                List<Flashcard> dueCards = flashcardService.listDueCardsBySubject(ctx.subjectId());
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("dueCount", dueCards.size());
                List<String> previews = new ArrayList<>();
                int limit = Math.min(5, dueCards.size());
                for (int i = 0; i < limit; i++) {
                    String q = dueCards.get(i).getQuestion();
                    previews.add(q.length() > 80 ? q.substring(0, 80) + "..." : q);
                }
                result.put("previews", previews);
                return objectMapper.writeValueAsString(result);
            } catch (Exception e) {
                return "{\"error\":\"获取到期闪卡失败: " + e.getMessage() + "\"}";
            }
        }
        if (ctx.docId() == null) return "{\"error\":\"未指定文档\"}";
        try {
            List<Flashcard> dueCards = flashcardService.listDueCards(ctx.docId());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("dueCount", dueCards.size());
            List<String> previews = new ArrayList<>();
            int limit = Math.min(5, dueCards.size());
            for (int i = 0; i < limit; i++) {
                String q = dueCards.get(i).getQuestion();
                previews.add(q.length() > 80 ? q.substring(0, 80) + "..." : q);
            }
            result.put("previews", previews);
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return "{\"error\":\"获取到期闪卡失败: " + e.getMessage() + "\"}";
        }
    }
}
