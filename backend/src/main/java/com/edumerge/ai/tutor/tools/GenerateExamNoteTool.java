package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.service.FlowNoteService;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;

import java.util.Map;

public class GenerateExamNoteTool implements TutorTool {

    private final FlowNoteService flowNoteService;
    private final ObjectMapper objectMapper;

    public GenerateExamNoteTool(FlowNoteService flowNoteService, ObjectMapper objectMapper) {
        this.flowNoteService = flowNoteService;
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("generate_exam_note")
                .description("从最近的对话中提取考点速记笔记并保存。当用户想总结笔记、整理考点时，直接调用此工具。topic 不传则自动提取全量对话考点。")
                .parameters(JsonObjectSchema.builder()
                        .addProperty("topic", JsonStringSchema.builder()
                                .description("笔记主题/范围描述（可选，不传提取全量对话考点）")
                                .build())
                        .build())
                .build();
    }

    @Override
    public boolean requiresConfirmation() { return true; }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) return "{\"error\":\"学科模式下暂不支持生成考点笔记，请进入具体文档使用\"}";
        if (ctx.docId() == null || ctx.userId() == null || ctx.sessionId() == null) {
            return "{\"error\":\"缺少文档、用户或会话信息\"}";
        }
        try {
            var notes = flowNoteService.extractFromChat(
                    ctx.docId(), ctx.docUuid(), ctx.userId(), ctx.sessionId(), 10);
            int count = notes != null ? notes.size() : 0;
            return objectMapper.writeValueAsString(Map.of(
                    "extracted", count,
                    "message", count > 0 ? "已从对话中提取 " + count + " 条考点笔记" : "未找到可提取的考点内容"
            ));
        } catch (Exception e) {
            return "{\"error\":\"提取笔记失败: " + e.getMessage() + "\"}";
        }
    }
}
