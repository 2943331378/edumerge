package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;

import java.util.List;
import java.util.Map;

/**
 * 澄清轮工具 — 当用户请求意图模糊时，Agent 调用此工具生成结构化可点击选项。
 * 前端渲染为可选芯片，用户点击后以结构化 payload 发送下一轮消息。
 */
public class AskClarifyTool implements TutorTool {

    private final ObjectMapper objectMapper;

    public AskClarifyTool(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public ToolSpecification spec() {
        return ToolSpecification.builder()
                .name("ask_clarify")
                .description("""
                        当用户请求意图不清晰、有多种理解方式，或缺少关键信息时调用。
                        调用此工具会向前端发送结构化选项，让用户一键选择明确意图。
                        典型场景：「帮我复习」(不知道复习什么)、「出点题」(不知道什么类型)、
                        「整理一下」(不知道整理方式)、「帮我学这个」(不知道学什么)。
                        不要猜用户意图——用这个工具让用户选。""")
                .parameters(JsonObjectSchema.builder()
                        .addProperty("question", JsonStringSchema.builder()
                                .description("向用户提出的澄清问题，如「你想怎么复习？」")
                                .build())
                        .addProperty("options", JsonArraySchema.builder()
                                .description("2-4个可点击选项，每个选项简短明确（≤15字），如'从薄弱点开始'、'复习到期闪卡'、'按大纲章节出题'")
                                .items(JsonStringSchema.builder().build())
                                .build())
                        .required("question", "options")
                        .build())
                .build();
    }

    @Override
    public boolean requiresConfirmation() { return false; }

    @Override
    public String execute(ToolContext ctx, Map<String, Object> args) {
        String question = (String) args.get("question");
        @SuppressWarnings("unchecked")
        List<String> options = args.get("options") instanceof List<?> l
                ? l.stream().map(String::valueOf).toList() : List.of();
        if (question == null || options.isEmpty()) {
            return "{\"error\":\"ask_clarify 需要 question 和 options 参数\"}";
        }
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "question", question,
                    "options", options
            ));
        } catch (Exception e) {
            return "{\"error\":\"序列化 clarify 数据失败: " + e.getMessage() + "\"}";
        }
    }
}
