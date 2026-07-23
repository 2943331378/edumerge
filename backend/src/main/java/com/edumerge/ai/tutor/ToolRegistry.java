package com.edumerge.ai.tutor;

import com.edumerge.ai.AiRagService;
import com.edumerge.ai.tutor.tools.*;
import com.edumerge.service.ChapterGenerateService;
import com.edumerge.service.DocumentOutlineService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.FlashcardService;
import com.edumerge.service.FlowNoteService;
import com.edumerge.service.QuizService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolSpecification;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

@Slf4j
@Component
public class ToolRegistry {

    private final Map<String, TutorTool> tools = new LinkedHashMap<>();
    private final ObjectMapper objectMapper;

    public ToolRegistry(DocumentService documentService,
                        DocumentOutlineService outlineService,
                        AiRagService aiRagService,
                        QuizService quizService,
                        FlashcardService flashcardService,
                        ChapterGenerateService chapterGenerateService,
                        FlowNoteService flowNoteService,
                        ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        register(new GetDocumentProfileTool(documentService));
        register(new GetOutlineSectionsTool(outlineService, objectMapper));
        register(new SearchDocumentTool(aiRagService));
        register(new GetWeaknessTool(quizService, objectMapper));
        register(new GetDueFlashcardsTool(flashcardService, objectMapper));
        register(new GetErrorBookTool(quizService, objectMapper));
        register(new GenerateQuizTool(chapterGenerateService, outlineService, objectMapper));
        register(new GenerateCardsTool(chapterGenerateService, outlineService, objectMapper));
        register(new GenerateExamNoteTool(flowNoteService, objectMapper));
        register(new AskClarifyTool(objectMapper));
        register(new OpenLearningActionTool());
    }

    private void register(TutorTool tool) {
        tools.put(tool.spec().name(), tool);
    }

    public List<ToolSpecification> readOnlySpecs() {
        return tools.values().stream()
                .filter(t -> !t.requiresConfirmation())
                .map(TutorTool::spec)
                .toList();
    }

    /** 仅生成类工具（需要确认的），用于 Agent 路径减少模型认知负荷 */
    public List<ToolSpecification> generationSpecs() {
        return tools.values().stream()
                .filter(TutorTool::requiresConfirmation)
                .map(TutorTool::spec)
                .toList();
    }

    public List<ToolSpecification> allSpecs() {
        return tools.values().stream()
                .map(TutorTool::spec)
                .toList();
    }

    public TutorTool get(String name) {
        return tools.get(name);
    }

    public ToolSpecification getSpec(String name) {
        TutorTool tool = tools.get(name);
        return tool != null ? tool.spec() : null;
    }

    public String execute(String toolName, String argumentsJson, ToolContext ctx) {
        TutorTool tool = tools.get(toolName);
        if (tool == null) {
            return "{\"error\":\"未知工具: " + toolName + "\"}";
        }
        try {
            Map<String, Object> args = (argumentsJson == null || argumentsJson.isBlank())
                    ? Map.of()
                    : objectMapper.readValue(argumentsJson, new TypeReference<Map<String, Object>>() {});
            String result = tool.execute(ctx, args);
            log.debug("工具执行完成: {} → {}chars", toolName, result.length());
            return result;
        } catch (Exception e) {
            log.error("工具执行异常: {} → {}", toolName, e.getMessage());
            return "{\"error\":\"工具执行失败: " + e.getMessage() + "\"}";
        }
    }

    public String displayName(String toolName) {
        return switch (toolName) {
            case "get_document_profile" -> "查看文档信息";
            case "get_outline_sections" -> "获取章节大纲";
            case "search_document" -> "检索文档内容";
            case "get_weakness" -> "分析薄弱点";
            case "get_due_flashcards" -> "查询到期闪卡";
            case "get_error_book" -> "查看错题本";
            case "generate_quiz_for_section" -> "生成章节测验";
            case "generate_cards_for_section" -> "生成章节闪卡";
            case "generate_exam_note" -> "生成考点笔记";
            case "ask_clarify" -> "询问偏好";
            case "open_learning_action" -> "跳转学习页面";
            default -> toolName;
        };
    }
}
