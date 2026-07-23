package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.dto.ChapterGenerateRequest;
import com.edumerge.service.ChapterGenerateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonIntegerSchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;

import java.util.List;
import java.util.Map;

public class GenerateQuizTool implements TutorTool {

    private final ChapterGenerateService chapterGenerateService;
    private final ObjectMapper objectMapper;

    public GenerateQuizTool(ChapterGenerateService chapterGenerateService, ObjectMapper objectMapper) {
        this.chapterGenerateService = chapterGenerateService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("generate_quiz_for_section")
                .description("为指定章节生成测验题目。当用户想出题、做练习、测试自己时，直接调用此工具执行。")
                .parameters(JsonObjectSchema.builder()
                        .addProperty("sectionId", JsonStringSchema.builder()
                                .description("章节ID（从 get_outline_sections 获取）")
                                .build())
                        .addProperty("count", JsonIntegerSchema.builder()
                                .description("生成题目数量，默认10")
                                .build())
                        .required("sectionId")
                        .build())
                .build();
    }

    @Override
    public boolean requiresConfirmation() { return true; }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        String sectionId = (String) args.get("sectionId");
        int count = args.containsKey("count") ? ((Number) args.get("count")).intValue() : 10;
        if (sectionId == null) return "{\"error\":\"缺少 sectionId 参数\"}";
        if (ctx.docId() == null || ctx.userId() == null) return "{\"error\":\"缺少文档或用户信息\"}";

        try {
            ChapterGenerateRequest req = new ChapterGenerateRequest();
            req.setContentTypes(List.of("QUIZ"));
            req.setTargetQuizCount(Math.min(count, 50));
            Map<String, Object> result = chapterGenerateService.generate(
                    ctx.docId(), ctx.userId(), sectionId, req);
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return "{\"error\":\"生成测验失败: " + e.getMessage() + "\"}";
        }
    }
}
