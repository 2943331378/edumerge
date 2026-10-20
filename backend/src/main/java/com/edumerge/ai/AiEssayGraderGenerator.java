package com.edumerge.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.DocumentChunk;
import com.edumerge.entity.EssaySubmission;
import com.edumerge.mapper.EssaySubmissionMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 主观题批改 AI 生成器 — 命题 + 批改
 */
@Slf4j
@Service
public class AiEssayGraderGenerator extends AiGeneratorBase {

    /** 成本计量归类：本生成器的模型调用统一记到该 action 下 */
    @Override
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.ESSAY_GRADE;
    }

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("contentChatModel")
    private ChatModel chatLanguageModel;

    @Autowired
    private EssaySubmissionMapper essaySubmissionMapper;

    /**
     * AI 生成 1 道简答/论述题，基于文档内容
     *
     * @param docId        文档 MySQL ID
     * @param docUuid      文档 Milvus UUID
     * @param sectionContext 大纲章节上下文 (可选)
     * @param startChunk   chunk 范围起始 (可选)
     * @param endChunk     chunk 范围结束 (可选)
     * @return {question, sourceSegment}，检索失败返回 null
     */
    public Map<String, String> generateQuestion(Long docId, String docUuid, String sectionContext,
                                                 Integer startChunk, Integer endChunk) {
        String context;
        String sourceSegment = "";
        List<EmbeddingMatch<TextSegment>> matches;

        if (startChunk != null && endChunk != null) {
            context = buildContextFromRange(docId, startChunk, endChunk);
            if (context.isEmpty()) {
                log.warn("按 chunk 范围未获取到内容: docId={}, range=[{},{}]", docId, startChunk, endChunk);
                return null;
            }
            // 取范围内的第一个 chunk 作为溯源片段
            List<DocumentChunk> chunks = documentChunkMapper.selectList(
                    new LambdaQueryWrapper<DocumentChunk>()
                            .eq(DocumentChunk::getDocumentId, docId)
                            .ge(DocumentChunk::getChunkIndex, startChunk)
                            .le(DocumentChunk::getChunkIndex, endChunk)
                            .orderByAsc(DocumentChunk::getChunkIndex)
                            .last("LIMIT 1"));
            if (!chunks.isEmpty()) {
                sourceSegment = truncate(chunks.get(0).getContent(), 500);
            }
            matches = List.of();
        } else {
            matches = retrieveTopChunks(docUuid, 12, "核心概念 定义 原理 论述要点 应用 采分点");
            if (matches.isEmpty()) {
                log.warn("未检索到文档块: docId={}", docId);
                return null;
            }
            context = buildContext(matches);
            sourceSegment = truncate(matches.get(0).embedded().text(), 500);
        }
        log.info("命题上下文提取完成: docId={}, 块数={}", docId, matches.size());

        String systemTemplate = """
                你是一位资深的研究生入学考试命题专家，精通各学科简答题和论述题的命制。

                {COMMON_RULES}

                # 任务
                基于提供的文档内容，命制 1 道高质量的简答题或论述题。

                # 命题要求
                - 考察深度理解而非记忆，要求考生分析、比较、论证或应用
                - 题干简洁明确，不超过 120 字
                - 隐含 4-8 个采分点（不对外展示，仅供后续批改参考）
                - 题目应具有区分度，能有效检测考生对核心概念的理解深度
                - 优先出对比辨析、场景应用、因果推理、条件边界类题目

                # 输出格式
                仅输出合法 JSON，不要 markdown 包裹:
                {"question": "题干内容", "points": ["采分点1", "采分点2", ...]}
                """;

        SystemMessage system = new SystemMessage(systemTemplate
                .replace("{COMMON_RULES}", buildCommonRules()));

        StringBuilder userSb = new StringBuilder();
        if (sectionContext != null && !sectionContext.isBlank()) {
            userSb.append("# 重点关注章节\n请重点围绕以下章节命制题目：").append(sectionContext.strip()).append("\n\n");
        }
        userSb.append("# 文档上下文\n").append(context).append("\n");
        userSb.append("请基于以上文档内容，命制 1 道简答或论述题");

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(system);
        messages.add(new UserMessage(userSb.toString()));

        try {
            ChatResponse response = chatJson(chatLanguageModel, messages);
            String raw = response.aiMessage().text();
            log.info("命题 LLM 响应: 长度={}", raw.length());

            String json = extractJsonObject(raw);
            if (json == null) {
                throw new IllegalStateException("命题响应不是合法 JSON");
            }
            Map<String, Object> root = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            String question = (String) root.get("question");
            if (question == null || question.isBlank()) {
                throw new IllegalStateException("命题响应缺少 question 字段");
            }

            Map<String, String> result = new LinkedHashMap<>();
            result.put("question", question);
            result.put("sourceSegment", sourceSegment);
            return result;
        } catch (Exception e) {
            log.error("命题生成失败: docId={}, error={}", docId, e.getMessage(), e);
            throw new IllegalStateException("AI 生成题目失败: " + e.getMessage());
        }
    }

    /**
     * 批改学生作答，落库并返回批改结果
     *
     * @param docId        文档 MySQL ID
     * @param userId       用户 ID
     * @param docUuid      文档 Milvus UUID
     * @param question     题目内容
     * @param answer       学生作答
     * @param sectionContext 大纲章节上下文 (可选)
     * @param startChunk   chunk 范围起始 (可选)
     * @param endChunk     chunk 范围结束 (可选)
     * @return 已落库的批改记录，检索失败返回 null
     */
    public EssaySubmission grade(Long docId, Long userId, String docUuid, String question, String answer,
                                  String sectionContext, Integer startChunk, Integer endChunk) {
        String context;
        if (startChunk != null && endChunk != null) {
            context = buildContextFromRange(docId, startChunk, endChunk);
            if (context.isEmpty()) {
                log.warn("按 chunk 范围未获取到内容, 回退语义搜索: docId={}, range=[{},{}]", docId, startChunk, endChunk);
                List<EmbeddingMatch<TextSegment>> matches = retrieveTopChunks(docUuid, 12,
                        "核心概念 定义 原理 论述要点 应用 采分点");
                if (matches.isEmpty()) { log.warn("未检索到文档块: docId={}", docId); return null; }
                context = buildContext(matches);
            }
        } else {
            List<EmbeddingMatch<TextSegment>> matches = retrieveTopChunks(docUuid, 12,
                    "核心概念 定义 原理 论述要点 应用 采分点");
            if (matches.isEmpty()) { log.warn("未检索到文档块: docId={}", docId); return null; }
            context = buildContext(matches);
        }
        log.info("批改上下文提取完成: docId={}", docId);

        String systemTemplate = """
                你是「EduMerge 阅卷导师」，一位严苛而公正的研究生入学考试阅卷教师。
                基于参考材料批改学生的简答/论述题。严格基于材料，严禁编造材料外的采分点。

                # 参考材料
                {CONTEXT}

                # 批改要求
                1. 采分点核对: 从参考材料中提炼本题应覆盖的采分点（4-8 个），逐个判断:
                   FULL=完整覆盖且准确; PARTIAL=部分覆盖或表述含糊; MISSED=完全未涉及
                   每个采分点输出 {{"point":"采分点描述","status":"FULL|PARTIAL|MISSED","note":"核对说明"}}
                2. 逐段批注: 对作答按段落引用原文给出针对性评语（2-5 条）:
                   每条输出 {{"quote":"引用的作答原文","comment":"评语"}}
                3. 评分: 0-100，以采分点覆盖率为核心，结构逻辑为次要; 不因字数多给分; 每档 10 分制递进
                4. 亮点 2-4 条、不足 2-4 条、改进建议 2-4 条（可执行、具体）
                5. 参考要点: 基于材料的完整答题要点，阅卷采分点风格，300 字以内

                # 输出格式
                仅输出合法 JSON，不要 markdown 包裹:
                {{"score":82,"pointCheck":[{{"point":"...","status":"FULL","note":"..."}}],"paragraphComments":[{{"quote":"...","comment":"..."}}],"strengths":["..."],"weaknesses":["..."],"suggestions":["..."],"referenceAnswer":"..."}}

                # 铁律
                - 材料未覆盖的内容不纳入采分点
                - 学生作答完全跑题 → 评分 ≤30 并明确指出
                - 评分客观，不因字数多给分
                """;

        String systemPrompt = systemTemplate.replace("{CONTEXT}", context);

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemPrompt));
        messages.add(new UserMessage("# 题目\n" + question + "\n\n# 学生作答\n" + answer));

        // 调用 LLM，解析失败重试 1 次
        String rawJson = null;
        Exception lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                ChatResponse response = chatJson(chatLanguageModel, messages);
                String raw = response.aiMessage().text();
                log.info("批改 LLM 响应 (attempt={}): 长度={}", attempt, raw.length());

                rawJson = extractJsonObject(raw);
                if (rawJson == null) {
                    lastError = new IllegalStateException("批改响应不是合法 JSON");
                    log.warn("批改解析失败 (attempt={}): 未提取到 JSON 对象", attempt);
                    continue;
                }
                // 验证可解析为 EssayFeedback
                objectMapper.readValue(rawJson, EssayFeedback.class);
                lastError = null;
                break;
            } catch (Exception e) {
                lastError = e;
                log.warn("批改 LLM 调用失败 (attempt={}): {}", attempt, e.getMessage());
            }
        }

        if (lastError != null) {
            throw new IllegalStateException("批改解析失败，请重试: " + lastError.getMessage());
        }

        // 解析并落库
        try {
            EssayFeedback feedback = objectMapper.readValue(rawJson, EssayFeedback.class);
            EssaySubmission submission = EssaySubmission.builder()
                    .userId(userId)
                    .docId(docId)
                    .question(question)
                    .answer(answer)
                    .score(feedback.getScore())
                    .feedbackJson(rawJson)
                    .sourceSegment(null)
                    .sectionId(null)
                    .build();
            essaySubmissionMapper.insert(submission);
            log.info("批改记录已落库: id={}, docId={}, score={}", submission.getId(), docId, feedback.getScore());
            return submission;
        } catch (Exception e) {
            log.error("批改落库失败: docId={}, error={}", docId, e.getMessage(), e);
            throw new IllegalStateException("批改记录保存失败: " + e.getMessage());
        }
    }
}
