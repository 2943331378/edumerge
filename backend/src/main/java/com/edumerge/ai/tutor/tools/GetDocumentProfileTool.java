package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.edumerge.entity.Document;
import com.edumerge.service.DocumentService;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;

import java.util.Map;

public class GetDocumentProfileTool implements TutorTool {

    private final DocumentService documentService;

    public GetDocumentProfileTool(DocumentService documentService) {
        this.documentService = documentService;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("get_document_profile")
                .description("获取当前文档的基本信息，包括标题、学习模式、考试方向、文本块数量等")
                .parameters(JsonObjectSchema.builder().build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        if (ctx.subjectId() != null) return "{\"error\":\"学科模式下暂不支持查看单文档画像，请进入具体文档使用\"}";
        if (ctx.docId() == null) return "{\"error\":\"未指定文档\"}";
        Document doc = documentService.getById(ctx.docId());
        if (doc == null) return "{\"error\":\"文档不存在\"}";
        return String.format(
                "{\"title\":\"%s\",\"studyMode\":\"%s\",\"examTrack\":\"%s\",\"chunkCount\":%d,\"status\":\"%s\"}",
                escape(doc.getTitle()),
                doc.getStudyMode() != null ? doc.getStudyMode() : "UNDERSTAND",
                doc.getExamTrack() != null ? doc.getExamTrack() : "CUSTOM",
                doc.getChunkCount() != null ? doc.getChunkCount() : 0,
                doc.getStatus() != null ? doc.getStatus() : "UNKNOWN"
        );
    }

    private String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
