package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.service.DocumentOutlineService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class GetOutlineSectionsTool implements TutorTool {

    private final DocumentOutlineService outlineService;
    private final ObjectMapper objectMapper;

    public GetOutlineSectionsTool(DocumentOutlineService outlineService, ObjectMapper objectMapper) {
        this.outlineService = outlineService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("get_outline_sections")
                .description("获取当前文档的章节目录大纲，返回各章节的ID、标题和文本块范围")
                .parameters(JsonObjectSchema.builder().build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) return "{\"error\":\"学科模式下暂不支持查看章节大纲，请进入具体文档使用\"}";
        if (ctx.docId() == null) return "{\"error\":\"未指定文档\"}";
        try {
            DocumentOutline outline = outlineService.getByDocId(ctx.docId());
            if (outline == null || outline.getOutlineJson() == null) {
                return "{\"error\":\"文档尚未生成大纲\"}";
            }
            Map<String, Object> outlineData = objectMapper.readValue(outline.getOutlineJson(),
                    new TypeReference<Map<String, Object>>() {});
            Object sectionsObj = outlineData.get("sections");
            if (!(sectionsObj instanceof List<?> sectionList)) {
                return "{\"sections\":[]}";
            }
            List<Map<String, Object>> result = new ArrayList<>();
            for (Object s : sectionList) {
                if (s instanceof Map<?, ?> sm) {
                    Map<String, Object> entry = new java.util.LinkedHashMap<>();
                    entry.put("id", sm.get("id"));
                    entry.put("title", sm.get("title"));
                    if (sm.get("startChunk") != null) entry.put("startChunk", sm.get("startChunk"));
                    if (sm.get("endChunk") != null) entry.put("endChunk", sm.get("endChunk"));
                    result.add(entry);
                }
            }
            return objectMapper.writeValueAsString(Map.of("sections", result));
        } catch (Exception e) {
            return "{\"error\":\"获取大纲失败: " + e.getMessage() + "\"}";
        }
    }
}
