package com.edumerge.ai;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 学习计划生成器 — 基于薄弱点+到期卡+考期倒计时编排 N 日学习计划
 */
@Slf4j
@Service
public class AiStudyPlannerGenerator extends AiGeneratorBase {

    /** 成本计量归类：本生成器的模型调用统一记到该 action 下 */
    @Override
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.STUDY_PLAN_GEN;
    }

    @Autowired
    @Qualifier("contentChatModel")
    private ChatModel chatLanguageModel;

    /**
     * 生成学习计划 JSON
     *
     * @param inputJson Service 层组装的学习数据 JSON
     * @return LLM 输出的计划 JSON 字符串 (含 days 数组)
     */
    public String generatePlanJson(String inputJson) {
        String systemPrompt = """
                你是 EduMerge 学习规划师。基于提供的学习数据生成一份 N 日学习计划。

                # 规划原则
                1. 高优先级: 薄弱知识点(准确率低的优先) → 到期闪卡 → 其余内容
                2. 每项任务 10-30 分钟，每天总时长不超过用户设定的每日分钟数
                3. 每天 2-5 个任务，避免认知过载
                4. 同一知识点的"学→练→测"间隔 1-2 天(间隔效应)
                5. 任务标题具体可执行(如"复习「行政强制」错题 5 道")，必须引用文档标题或知识点名
                6. 最后一天安排整体回顾

                # 活动类型
                READ_NOTE(读笔记/教材回顾, 15-25分钟) | REVIEW_CARDS(复习闪卡, 10-20分钟) | TAKE_QUIZ(章节测验, 20-40分钟) | WRITE_ESSAY(论述题练习, 20-40分钟)

                # 铁律
                - 任务必须来自输入数据中的文档和知识点，禁止编造不存在的文档或概念
                - docId 只能引用输入数据中提供的文档ID，未提供则填 null
                - conceptName 只能引用输入数据中出现的概念名称
                - 仅输出合法 JSON，不要 markdown 包裹，不要添加任何解释文字
                - 确保 { 和 } 配对完整

                # 输出格式
                {"title": "N 日学习计划", "days": [{"dayIndex": 1, "items": [{"title": "...", "activityType": "READ_NOTE", "estimatedMinutes": 20, "docId": 5, "conceptName": "..."}]}]}
                """;

        SystemMessage system = new SystemMessage(systemPrompt);
        UserMessage user = new UserMessage("# 学习数据\n" + inputJson + "\n\n请基于以上数据生成学习计划，严格按输出格式返回 JSON。");

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(system);
        messages.add(user);

        try {
            ChatResponse response = chatJson(chatLanguageModel, messages);
            String raw = response.aiMessage().text();
            log.info("学习计划 LLM 响应: 长度={}", raw.length());

            String json = extractJsonObject(raw);
            if (json == null) {
                throw new IllegalStateException("学习计划响应不是合法 JSON");
            }
            return json;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.error("学习计划生成失败: {}", e.getMessage(), e);
            throw new IllegalStateException("学习计划生成失败，请重试: " + e.getMessage());
        }
    }
}
