package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.dto.ChapterGenerateRequest;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.service.ChapterGenerateService;
import com.edumerge.service.DocumentOutlineService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonIntegerSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

@Slf4j
public class GenerateCardsTool implements TutorTool {

    private final ChapterGenerateService chapterGenerateService;
    private final DocumentOutlineService outlineService;
    private final ObjectMapper objectMapper;

    public GenerateCardsTool(ChapterGenerateService chapterGenerateService,
                            DocumentOutlineService outlineService, ObjectMapper objectMapper) {
        this.chapterGenerateService = chapterGenerateService;
        this.outlineService = outlineService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("generate_cards_for_section")
                .description("为指定章节生成记忆闪卡。当用户想背知识点、做闪卡复习时，直接调用此工具执行。不指定章节则默认使用第一个章节。")
                .parameters(JsonObjectSchema.builder()
                        .addProperty("sectionId", JsonStringSchema.builder()
                                .description("章节ID（从 get_outline_sections 获取）。不传则自动使用第一个章节")
                                .build())
                        .addProperty("count", JsonIntegerSchema.builder()
                                .description("生成闪卡数量，默认15")
                                .build())
                        .build())
                .build();
    }

    @Override
    public boolean requiresConfirmation() { return true; }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) return "{\"error\":\"学科模式下暂不支持按章节生成闪卡，请进入具体文档使用\"}";
        String sectionId = (String) args.get("sectionId");
        int count = args.containsKey("count") ? ((Number) args.get("count")).intValue() : 15;
        if (ctx.docId() == null || ctx.userId() == null) return "{\"error\":\"缺少文档或用户信息\"}";

        // sectionId 不再 required：未提供时自动取第一个章节
        if (sectionId == null || sectionId.isBlank()) {
            sectionId = resolveFirstSectionId(ctx.docId());
            if (sectionId == null) return "{\"error\":\"文档无大纲章节，请先在文档大纲中选择章节\"}";
            log.info("GenerateCards: 自动选用第一个章节 sectionId={}", sectionId);
        }

        try {
            ChapterGenerateRequest req = new ChapterGenerateRequest();
            req.setContentTypes(List.of("FLASHCARD"));
            req.setTargetCardCount(Math.min(count, 60));
            Map<String, Object> result = chapterGenerateService.generate(
                    ctx.docId(), ctx.userId(), sectionId, req);
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return "{\"error\":\"生成闪卡失败: " + e.getMessage() + "\"}";
        }
    }

    private String resolveFirstSectionId(Long docId) {
        try {
            DocumentOutline outline = outlineService.getByDocId(docId);
            if (outline == null || outline.getOutlineJson() == null) return null;
            Map<String, Object> outlineData = objectMapper.readValue(
                    outline.getOutlineJson(), new TypeReference<Map<String, Object>>() {});
            Object sectionsObj = outlineData.get("sections");
            if (!(sectionsObj instanceof List<?> sectionList) || sectionList.isEmpty()) return null;
            // 递归找到第一个叶子节点 (没有 children 或 children 为空)
            for (Object sec : sectionList) {
                if (sec instanceof Map<?, ?> sm) {
                    String id = findFirstLeaf((Map<String, Object>) sm);
                    if (id != null) return id;
                }
            }
            return null;
        } catch (Exception e) {
            log.warn("解析文档大纲取第一章节失败: docId={}, error={}", docId, e.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private String findFirstLeaf(Map<String, Object> section) {
        Object childrenObj = section.get("children");
        if (!(childrenObj instanceof List<?> children) || children.isEmpty()) {
            return (String) section.get("id");
        }
        for (Object child : children) {
            if (child instanceof Map<?, ?> cm) {
                String id = findFirstLeaf((Map<String, Object>) cm);
                if (id != null) return id;
            }
        }
        return null;
    }
}
