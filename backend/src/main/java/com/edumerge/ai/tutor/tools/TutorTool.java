package com.edumerge.ai.tutor.tools;

import com.edumerge.ai.tutor.ToolContext;
import dev.langchain4j.agent.tool.ToolSpecification;

import java.util.Map;

public interface TutorTool {
    ToolSpecification spec();
    String execute(ToolContext ctx, Map<String, Object> args);
    default boolean requiresConfirmation() { return false; }
}
