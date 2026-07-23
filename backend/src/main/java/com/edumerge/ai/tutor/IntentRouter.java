package com.edumerge.ai.tutor;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
public class IntentRouter {

    public enum Intent { FAST, AGENT, CLARIFY }

    private final List<String> agentKeywords;

    public IntentRouter(@Value("${app.tutor.intent-router.agent-keywords:生成,出题,做套卷,帮我准备,规划复习,针对错题,薄弱,到期复习,出几道,做练习,帮我出,总结一下笔记,道题,出点题,出个题,做个题,来几道,来点题,帮我做,帮我生成,帮我总结}") String agentKeywordsCsv) {
        this.agentKeywords = List.of(agentKeywordsCsv.split(","));
    }

    public Intent classify(String message, String documentId, String sectionId) {
        try {
            if (message == null || message.isBlank()) return Intent.FAST;

            for (String keyword : agentKeywords) {
                if (message.contains(keyword.trim())) {
                    log.info("IntentRouter: 匹配关键词 '{}' → AGENT, message='{}'", keyword.trim(),
                            message.length() > 50 ? message.substring(0, 50) + "..." : message);
                    return Intent.AGENT;
                }
            }

            if (message.length() < 6 && documentId == null && sectionId == null) {
                log.info("IntentRouter: 短消息无上下文 → CLARIFY, message='{}'", message);
                return Intent.CLARIFY;
            }

            log.debug("IntentRouter: 无匹配 → FAST, message='{}'",
                    message.length() > 50 ? message.substring(0, 50) + "..." : message);
            return Intent.FAST;
        } catch (Exception e) {
            log.debug("IntentRouter 异常, 降级为 FAST: {}", e.getMessage());
            return Intent.FAST;
        }
    }
}
