package com.edumerge.ai;

import com.edumerge.ai.model.ModelContextHolder;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Map;

/**
 * AI 学习资料生成器（主题 → 大纲 → 结构化 Markdown 讲义）。
 * 架构红线: LangChain4j 隔离在 ai 包。生成内容落盘为 .md 文档后进入既有 6 步处理流水线，
 * 与上传文档完全同权（chunk/embed/出题/闪卡/对话）。
 */
@Slf4j
@Service
public class AiDocumentGenerator extends AiGeneratorBase {

    /** 成本计量归类：本生成器的模型调用统一记到该 action 下 */
    @Override
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.DOC_GEN;
    }

    @Autowired
    @Qualifier("contentChatModel")
    private ChatModel chatLanguageModel;

    @Autowired
    @Qualifier("asyncExecutor")
    private java.util.concurrent.ExecutorService sectionExecutor;

    /** 生成资料结构 */
    public record Section(String title, String summary) {}

    public record AiOutline(String title, String description, List<Section> sections) {}

    private static final String OUTLINE_SYSTEM = """
            你是一位资深的教学资料策划专家。用户想学习一个主题，请为它设计一份结构化的学习讲义大纲。

            # 要求
            - 划分 3-6 个章节，覆盖该主题的完整知识体系，由浅入深：基础概念 → 原理机制 → 实践应用 → 进阶辨析
            - title: 资料标题，20 字以内，不加书名号
            - description: 一句话概括资料内容与适合人群，80 字以内
            - 每章 title 16 字以内；summary 用一句话概括本章要讲清什么（60 字以内）

            # 输出格式（仅输出 JSON，不要任何其他文字）
            {"title":"...","description":"...","sections":[{"title":"...","summary":"..."}]}
            """;

    private static final String SECTION_SYSTEM = """
            你是一位擅长「由浅入深 + 类比举例」的教学讲义写作专家。请为学习讲义的指定章节撰写正文。

            # 写作要求
            - 输出纯 Markdown 正文（从二级标题 ## 开始，不要输出一级标题，不要用代码块包裹全文）
            - 篇幅 800-1500 字，信息密度要高，拒绝空话套话
            - 结构建议：概念定义 → 原理讲解（先直觉/类比，再严格表述）→ 典型例子 → 易错点或易混淆辨析 → 本章要点小结（列表）
            - 涉及对比、分类、参数时优先使用 Markdown 表格；涉及步骤流程时使用有序列表
            - 数学公式用行内/块级 LaTeX（$...$ / $$...$$）；代码示例用 ``` 代码块
            - 面向考试与深度理解：覆盖「为什么」和「怎么用」，不要停留在名词解释层面
            - 只写本章内容，不要预告其他章节
            """;

    /** 主题 → 大纲（单次 LLM 调用） */
    @SuppressWarnings("unchecked")
    public AiOutline generateOutline(String topic) {
        List<ChatMessage> messages = List.of(
                new SystemMessage(OUTLINE_SYSTEM),
                new UserMessage("学习主题：" + topic));
        String raw = chatJson(chatLanguageModel, messages).aiMessage().text();
        String json = extractJsonObject(raw);
        if (json == null) throw new IllegalStateException("AI 未返回有效大纲 JSON");
        try {
            Map<String, Object> map = objectMapper.readValue(json, Map.class);
            String title = str(map.get("title"));
            String description = str(map.get("description"));
            List<Section> sections = new ArrayList<>();
            if (map.get("sections") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> s) {
                        sections.add(new Section(str(s.get("title")), str(s.get("summary"))));
                    }
                }
            }
            if (title == null || sections.isEmpty()) {
                throw new IllegalStateException("大纲缺少标题或章节");
            }
            return new AiOutline(title, description, sections);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("大纲解析失败: " + e.getMessage(), e);
        }
    }

    /** 生成单章正文（Markdown） */
    public String generateSection(String topic, String docTitle, Section section) {
        String userPrompt = """
                学习主题：%s
                资料标题：%s
                本章标题：%s
                本章概要：%s

                请撰写本章正文。
                """.stripIndent();
        List<ChatMessage> messages = List.of(
                new SystemMessage(SECTION_SYSTEM),
                new UserMessage(userPrompt.formatted(topic, docTitle, section.title(),
                        section.summary() == null ? "" : section.summary())));
        ChatResponse response = chatContent(chatLanguageModel, messages);
        String text = response.aiMessage().text();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException("章节内容生成失败: " + section.title());
        }
        return text.trim();
    }

    /** 并行生成全部章节并拼接为完整 Markdown 文档 */
    public String generateFullMarkdown(String topic, AiOutline outline) {
        List<Section> sections = outline.sections();
        // 并行生成（每章一个任务，asyncExecutor 线程池 + 显式传递用户模型上下文），任一失败整体失败
        List<java.util.concurrent.CompletableFuture<String>> futures = sections.stream()
                .map(s -> java.util.concurrent.CompletableFuture.supplyAsync(
                        ModelContextHolder.wrap(() -> {
                            try {
                                return generateSection(topic, outline.title(), s);
                            } catch (Exception e) {
                                throw new RuntimeException("章节「" + s.title() + "」生成失败: " + e.getMessage(), e);
                            }
                        }), sectionExecutor))
                .toList();
        List<String> parts = new ArrayList<>();
        for (var f : futures) parts.add(f.join());

        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(outline.title()).append("\n\n");
        if (outline.description() != null && !outline.description().isBlank()) {
            sb.append("> ").append(outline.description()).append("\n\n");
        }
        for (int i = 0; i < sections.size(); i++) {
            sb.append("---\n\n").append(parts.get(i)).append("\n\n");
        }
        log.info("AI 讲义全文已生成: title={}, 章节数={}, 总字数={}", outline.title(), sections.size(), sb.length());
        return sb.toString();
    }

    private String str(Object o) {
        return o == null ? null : o.toString().trim();
    }
}
