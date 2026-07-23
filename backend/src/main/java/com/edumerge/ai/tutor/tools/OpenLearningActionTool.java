package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;

import java.util.Map;

public class OpenLearningActionTool implements TutorTool {

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("open_learning_action")
                .description("返回一个前端跳转指令，让用户跳转到对应的学习页面（如刷题、刷闪卡、查看笔记）")
                .parameters(JsonObjectSchema.builder()
                        .addProperty("action", JsonStringSchema.builder()
                                .description("跳转类型: open_quiz | open_flashcards | open_notes | open_error_book")
                                .build())
                        .addProperty("targetId", JsonStringSchema.builder()
                                .description("目标ID（如 deckId），可选")
                                .build())
                        .required("action")
                        .build())
                .build();
    }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        String action = (String) args.get("action");
        String targetId = args.containsKey("targetId") ? String.valueOf(args.get("targetId")) : "";
        if (action == null) return "{\"error\":\"缺少 action 参数\"}";
        return String.format("{\"action\":\"%s\",\"targetId\":\"%s\"}", action, targetId);
    }
}
