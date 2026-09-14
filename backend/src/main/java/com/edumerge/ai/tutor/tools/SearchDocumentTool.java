package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.AiRagService;
import com.edumerge.ai.tutor.ToolContext;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.store.embedding.EmbeddingMatch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SearchDocumentTool implements TutorTool {

    private final AiRagService aiRagService;

    public SearchDocumentTool(AiRagService aiRagService) {
        this.aiRagService = aiRagService;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("search_document")
                .description("在当前学习资料范围（文档或学科全部文档）中检索与查询最相关的文本片段，返回前3个匹配结果及其相关度分数")
                .parameters(JsonObjectSchema.builder()
                        .addProperty("query", JsonStringSchema.builder()
                                .description("检索查询内容")
                                .build())
                        .required("query")
                        .build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        String query = (String) args.get("query");
        if (query == null || query.isBlank()) return "{\"error\":\"缺少 query 参数\"}";
        if (ctx.subjectDocUuids() != null && !ctx.subjectDocUuids().isEmpty()) {
            // 学科模式：跨文档检索
            try {
                List<EmbeddingMatch<TextSegment>> matches = aiRagService.retrieveMatchesByDocUuids(query, ctx.subjectDocUuids(), null);
                List<Map<String, Object>> results = new ArrayList<>();
                int limit = Math.min(3, matches.size());
                for (int i = 0; i < limit; i++) {
                    EmbeddingMatch<TextSegment> m = matches.get(i);
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("rank", i + 1);
                    entry.put("score", Math.round(m.score() * 100.0) / 100.0);
                    String text = m.embedded().text();
                    entry.put("content", text.length() > 300 ? text.substring(0, 300) + "..." : text);
                    results.add(entry);
                }
                return new com.fasterxml.jackson.databind.ObjectMapper()
                        .writeValueAsString(Map.of("results", results, "total", matches.size(), "scope", "subject"));
            } catch (Exception e) {
                return "{\"error\":\"检索失败: " + e.getMessage() + "\"}";
            }
        }
        if (ctx.docUuid() == null) return "{\"error\":\"未指定文档\"}";
        try {
            List<EmbeddingMatch<TextSegment>> matches = aiRagService.retrieveMatches(query, ctx.docUuid(), null);
            List<Map<String, Object>> results = new ArrayList<>();
            int limit = Math.min(3, matches.size());
            for (int i = 0; i < limit; i++) {
                EmbeddingMatch<TextSegment> m = matches.get(i);
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("rank", i + 1);
                entry.put("score", Math.round(m.score() * 100.0) / 100.0);
                String text = m.embedded().text();
                entry.put("content", text.length() > 300 ? text.substring(0, 300) + "..." : text);
                results.add(entry);
            }
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(Map.of("results", results, "total", matches.size()));
        } catch (Exception e) {
            return "{\"error\":\"检索失败: " + e.getMessage() + "\"}";
        }
    }
}
