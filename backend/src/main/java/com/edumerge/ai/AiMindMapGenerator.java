package com.edumerge.ai;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import com.edumerge.enums.StudyMode;
import com.edumerge.enums.ExamTrack;
import com.edumerge.ai.prompt.ExamTrackRules;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * AI 思维导图生成器 (架构红线: LangChain4j 隔离在 ai 包)
 *
 * 核心流程: Milvus 检索非结构化文本块 → LLM 提取层级知识结构 → 输出 Markdown 格式思维导图
 * 体现"非结构化数据 → 结构化知识"的数据治理转化路径
 *
 * 双模式: UNDERSTAND（概念理解导向）/ EXAM（考点地图导向），提示词与 nodeData schema 分别设计。
 */
@Slf4j
@Service
public class AiMindMapGenerator extends AiGeneratorBase {

    /** 成本计量归类：本生成器的模型调用统一记到该 action 下 */
    @Override
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.MINDMAP_GEN;
    }

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("contentChatModel")
    private ChatModel chatLanguageModel;

    @Autowired
    @Qualifier("streamingContentChatModel")
    private StreamingChatModel streamingModel;

    // ===== 双模式思维导图系统提示词 =====

    /** UNDERSTAND 模式 — 概念理解导向：节点写"概念—本质"，nodeData=essence/why/analogy/connection */
    private static final String UNDERSTAND_MINDMAP_TEMPLATE = """
            你是面向「理解模式」的 AI 知识架构师——目标是帮用户真正看懂知识的结构与联系，而不是罗列名词或出题。

            {COMMON_RULES}
            {SUBJECT_GUIDE}

            # 任务
            从文档中提取「概念层级 + 关系网络」，输出两层内容：
            1. Markmap 格式的思维导图（纯 Markdown 层级列表）
            2. 每个关键概念节点的理解增强信息

            # Markmap 设计原则（理解模式）
            1. 4 级以内：中心主题 → 一级分支（大概念）→ 二级分支（子概念）→ 叶子（要点）
            2. 节点不要只写名词！写成「概念 — 一句话本质」（总长 ≤ 25 字），看图就能 get 到意思
            3. 体现联系：节点后可用「→ X」「⇄ X」标注与其他概念的关联或对比
            4. 凸显枢纽概念（连接多个分支的核心节点）

            # 理解增强字段（仅为深度>=2 的关键节点生成，上限 8 个）
            - essence: 一句话讲清这个概念到底是什么（30-60 字）
            - why: 它为什么存在 / 解决什么问题（40-80 字）
            - analogy: 一个直观类比或生活例子；无则 ""
            - connection: 与哪些概念关联或对比，一句话点清异同（40-80 字）

            # 关键概念选取标准（理解模式）
            - 优先枢纽概念（被多个概念依赖或引用）
            - 优先易混淆概念（需对比才能分清）
            - 优先有推导/因果关系的概念
            - 同一父节点下子节点不超过 3 个有增强信息

            # 输出格式（仅输出 JSON，不要任何引导语或结束语）
            {
              "markmap": "# 中心主题\\n## 概念 — 本质\\n### 子概念 — 本质",
              "nodes": [
                {"heading":"子概念名","essence":"...","why":"...","analogy":"...","connection":"..."}
              ]
            }
            heading 必须与 markmap 中对应节点标题一致（忽略首尾空格和标点差异）。
            nodes 按 markmap 中出现顺序排列。
            """;

    /** EXAM 模式 — 考点地图导向：节点写"考点（题型/权重）"，nodeData=examPoint/questionType/technique/mistake/examRef/weight */
    private static final String EXAM_MINDMAP_TEMPLATE = """
            你是面向「应试模式」的 AI 考点地图师——导图是一张「考点地图」，帮考生看清考什么、怎么考、怎么拿分，而不是泛泛的知识罗列。

            {COMMON_RULES}
            {SUBJECT_GUIDE}
            当前备考赛道：{TRACK_LABEL}。命题策略：
            {TRACK_RULES}

            # 任务
            从文档中提取「考点树」，输出两层内容：
            1. Markmap 格式的思维导图（纯 Markdown 层级列表）
            2. 每个关键考点的应试增强信息

            # Markmap 设计原则（应试模式）
            1. 4 级以内：章节主题 → 一级分支（大考点）→ 二级分支（子考点）→ 叶子（题型/得分点）
            2. 节点写成「考点名（题型/权重）」，如「行政处罚 — 单选高频」，不要只写名词
            3. 按命题权重组织：高频考点放显眼分支，低频考点合并
            4. 标注题型：单选/多选/判断/简答/案例

            # 应试增强字段（只为深度>=2 的关键考点生成，上限 8 个）
            - examPoint: 考点短名
            - questionType: 典型题型（单选/多选/判断/填空/简答/案例，多个用顿号分隔）
            - technique: 解题技巧或答题套路（30-80 字）
            - mistake: 最常犯的错误或陷阱（20-50 字）
            - examRef: 真题中典型出现方式；无具体真题则写考察方向
            - weight: high | mid | low

            # 关键考点选取标准（应试模式）
            - 优先高频考点、有真题的考点
            - 优先易错点、有陷阱的考点
            - 优先分值高的（简答/案例 > 选择）
            - 同一父节点下子节点不超过 3 个有增强信息

            # 输出格式（仅输出 JSON，不要任何引导语或结束语）
            {
              "markmap": "# 章节主题\\n## 大考点（题型）\\n### 子考点 — 得分点",
              "nodes": [
                {"heading":"子考点名","examPoint":"...","questionType":"...","technique":"...","mistake":"...","examRef":"...","weight":"high"}
              ]
            }
            heading 必须与 markmap 中对应节点标题一致（忽略首尾空格和标点差异）。
            nodes 按 markmap 中出现顺序排列。
            """;

    /**
     * 根据文档内容生成思维导图
     * @param docId   文档数据库 ID
     * @param docUuid 文档 Milvus UUID (用于向量检索)
     * @param studyMode 学习模式 UNDERSTAND / EXAM（null 视为 UNDERSTAND）
     * @param examTrack 应试赛道（仅 EXAM 模式生效，null 视为 CUSTOM）
     * @return 生成结果 (含 title、content)
     */
    public MindMapResult generate(Long docId, String docUuid, String sectionContext,
                                    Integer startChunk, Integer endChunk,
                                    String studyMode, String examTrack) {
        long startTime = System.currentTimeMillis();

        String context;
        int chunkCount;
        if (startChunk != null && endChunk != null) {
            context = buildContextFromRange(docId, startChunk, endChunk);
            if (context.isEmpty()) {
                log.warn("按 chunk 范围未获取到内容, 回退语义搜索: docId={}, range=[{},{}]", docId, startChunk, endChunk);
                List<EmbeddingMatch<TextSegment>> fallback = retrieveTopChunks(docUuid, 12,
                        "文档结构 章节标题 核心主题 关键概念 层级关系 目录大纲 主要内容");
                if (fallback.isEmpty()) { return MindMapResult.empty(); }
                context = buildContextWithPages(fallback);
                chunkCount = fallback.size();
            } else {
                chunkCount = endChunk - startChunk + 1;
            }
        } else {
            List<EmbeddingMatch<TextSegment>> matches = retrieveTopChunks(docUuid, 12,
                    "文档结构 章节标题 核心主题 关键概念 层级关系 目录大纲 主要内容");
            if (matches.isEmpty()) {
                log.warn("未检索到文档块: docId={}, docUuid={}", docId, docUuid);
                return MindMapResult.empty();
            }
            context = buildContextWithPages(matches);
            chunkCount = matches.size();
        }
        String subjectType = getSubjectType(docId);
        log.info("思维导图上下文构建完成: docId={}, mode={}, 块数={}, 耗时={}ms", docId, studyMode, chunkCount, System.currentTimeMillis() - startTime);

        long llmStart = System.currentTimeMillis();
        String rawResponse = callLLM(context, sectionContext, subjectType, studyMode, examTrack);
        log.info("LLM 思维导图生成完成: docId={}, 长度={}, LLM耗时={}ms", docId, rawResponse.length(), System.currentTimeMillis() - llmStart);

        ParsedResult parsed = parseJsonResponse(rawResponse);
        if (parsed == null) {
            log.error("思维导图 JSON 解析失败: docId={}, rawPreview={}", docId,
                    rawResponse.substring(0, Math.min(200, rawResponse.length())));
            // 降级：尝试作为纯 Markdown 解析
            String cleaned = cleanMarkdown(rawResponse);
            if (isValidMindMap(cleaned)) {
                String title = extractTitle(cleaned);
                log.warn("思维导图降级为纯 Markdown 模式: docId={}", docId);
                return MindMapResult.success(title, cleaned, null);
            }
            return MindMapResult.empty();
        }

        String markdown = cleanMarkdown(parsed.markmap);
        if (!isValidMindMap(markdown)) {
            log.error("思维导图 markmap 格式验证失败: docId={}", docId);
            return MindMapResult.empty();
        }

        String title = extractTitle(markdown);
        log.info("思维导图内容生成完成: docId={}, title={}, nodeData条目={}", docId, title,
                parsed.nodeData != null ? parsed.nodeData.length() : 0);
        return MindMapResult.success(title, markdown, parsed.nodeData);
    }

    /**
     * 流式生成思维导图 — 逐 token 回调, 完成后返回完整结果
     */
    public MindMapResult generateStream(Long docId, String docUuid, String sectionContext,
                                         Integer startChunk, Integer endChunk,
                                         String studyMode, String examTrack, Consumer<String> onToken) {
        long startTime = System.currentTimeMillis();
        String context;
        if (startChunk != null && endChunk != null) {
            context = buildContextFromRange(docId, startChunk, endChunk);
            if (context.isEmpty()) {
                List<EmbeddingMatch<TextSegment>> fallback = retrieveTopChunks(docUuid, 12,
                        "文档结构 章节标题 核心主题 关键概念 层级关系 目录大纲 主要内容");
                if (fallback.isEmpty()) return MindMapResult.empty();
                context = buildContextWithPages(fallback);
            }
        } else {
            List<EmbeddingMatch<TextSegment>> matches = retrieveTopChunks(docUuid, 12,
                    "文档结构 章节标题 核心主题 关键概念 层级关系 目录大纲 主要内容");
            if (matches.isEmpty()) return MindMapResult.empty();
            context = buildContextWithPages(matches);
        }
        String subjectType = getSubjectType(docId);
        log.info("流式思维导图上下文构建完成: docId={}, mode={}, 耗时={}ms", docId, studyMode, System.currentTimeMillis() - startTime);

        List<ChatMessage> messages = buildMindMapMessages(context, sectionContext, subjectType, studyMode, examTrack);
        return streamAndParse(docId, messages, onToken);
    }

    /**
     * 学科级流式生成：跨学科内全部文档检索（无单一 docId）。
     * 用于学科空间「统一图谱」——多文档知识点归并为一张导图。
     */
    public MindMapResult generateStreamForSubject(List<String> docUuids, String studyMode, String examTrack,
                                                   Consumer<String> onToken) {
        long startTime = System.currentTimeMillis();
        List<EmbeddingMatch<TextSegment>> matches = retrieveTopChunksByDocUuids(docUuids, 16,
                "文档结构 章节标题 核心主题 关键概念 层级关系 目录大纲 主要内容 跨文档关联");
        if (matches.isEmpty()) {
            log.warn("学科思维导图未检索到文档块: docCount={}", docUuids != null ? docUuids.size() : 0);
            return MindMapResult.empty();
        }
        String context = buildContextWithPages(matches);
        String subjectType = getSubjectType(null); // GENERAL 分类，学科级不做单文档学科推断
        log.info("学科思维导图上下文构建完成: 文档数={}, 块数={}, mode={}, 耗时={}ms",
                docUuids != null ? docUuids.size() : 0, matches.size(), studyMode, System.currentTimeMillis() - startTime);

        List<ChatMessage> messages = buildMindMapMessages(context, null, subjectType, studyMode, examTrack);
        return streamAndParse(null, messages, onToken);
    }

    /** 流式调用 LLM 并解析结果（单文档 / 学科级共用） */
    private MindMapResult streamAndParse(Object logId, List<ChatMessage> messages, Consumer<String> onToken) {
        // 流式调用 LLM (DeepSeek 支持真正的流式回调)
        StringBuilder fullContent = new StringBuilder();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        long llmStart = System.currentTimeMillis();
        try {
            AI_CIRCUIT_BREAKER.execute(() -> {
                streamingModel.chat(messages, new StreamingChatResponseHandler() {
                    @Override
                    public void onPartialResponse(String token) {
                        fullContent.append(token);
                        onToken.accept(token);
                    }
                    @Override
                    public void onCompleteResponse(ChatResponse response) {
                        log.info("流式思维导图 LLM 完成: ref={}, 长度={}, 耗时={}ms",
                                logId, fullContent.length(), System.currentTimeMillis() - llmStart);
                        latch.countDown();
                    }
                    @Override
                    public void onError(Throwable error) {
                        errorRef.set(error);
                        log.error("流式思维导图 LLM 错误: ref={}, error={}", logId, error.getMessage(), error);
                        latch.countDown();
                    }
                });
                try {
                    if (!latch.await(5, java.util.concurrent.TimeUnit.MINUTES)) {
                        log.error("流式思维导图 LLM 超时: ref={}", logId);
                        errorRef.set(new RuntimeException("LLM 调用超时"));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    errorRef.set(e);
                }
                if (errorRef.get() != null) throw new RuntimeException(errorRef.get());
                return null;
            });
        } catch (Exception e) {
            log.error("流式思维导图生成异常: ref={}, error={}", logId, e.getMessage(), e);
            String partial = cleanMarkdown(fullContent.toString());
            if (!partial.isBlank()) {
                String title = extractTitle(partial);
                return MindMapResult.success(title, partial, null);
            }
            return MindMapResult.empty();
        }

        String rawResponse = fullContent.toString();
        ParsedResult parsed = parseJsonResponse(rawResponse);
        if (parsed == null) {
            String cleaned = cleanMarkdown(rawResponse);
            if (!isValidMindMap(cleaned)) {
                log.error("思维导图格式验证失败: ref={}, contentPreview={}", logId,
                        cleaned.substring(0, Math.min(300, cleaned.length())));
                return MindMapResult.empty();
            }
            String title = extractTitle(cleaned);
            log.warn("流式思维导图降级为纯 Markdown 模式: ref={}", logId);
            return MindMapResult.success(title, cleaned, null);
        }
        String markdown = cleanMarkdown(parsed.markmap);
        if (!isValidMindMap(markdown)) { return MindMapResult.empty(); }
        String title = extractTitle(markdown);
        return MindMapResult.success(title, markdown, parsed.nodeData);
    }

    private String callLLM(String context, String sectionContext, String subjectType, String studyMode, String examTrack) {
        List<ChatMessage> messages = buildMindMapMessages(context, sectionContext, subjectType, studyMode, examTrack);
        ChatResponse response = chatJson(chatLanguageModel, messages);
        return response.aiMessage().text();
    }

    private List<ChatMessage> buildMindMapMessages(String context, String sectionContext, String subjectType, String studyMode, String examTrack) {
        StudyMode mode = (studyMode != null && !studyMode.isBlank()) ? StudyMode.from(studyMode) : StudyMode.UNDERSTAND;
        String subjectGuide = buildMindMapSubjectGuide(subjectType);
        final String systemTemplate;
        if (mode == StudyMode.EXAM) {
            String trackStr = (examTrack != null && !examTrack.isBlank()) ? examTrack : "CUSTOM";
            String trackLabel = ExamTrackRules.trackLabel(trackStr);
            String trackRules = ExamTrackRules.buildExamTrackRules(trackStr);
            systemTemplate = EXAM_MINDMAP_TEMPLATE
                    .replace("{TRACK_LABEL}", trackLabel)
                    .replace("{TRACK_RULES}", trackRules);
        } else {
            systemTemplate = UNDERSTAND_MINDMAP_TEMPLATE;
        }
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemTemplate
                .replace("{COMMON_RULES}", buildCommonRules())
                .replace("{SUBJECT_GUIDE}", subjectGuide)));

        StringBuilder userSb = new StringBuilder();
        if (sectionContext != null && !sectionContext.isBlank()) {
            userSb.append("# 重点关注章节\n请重点围绕以下章节生成思维导图，但保持整体结构完整:\n").append(sectionContext.strip()).append("\n\n");
        }
        userSb.append("# 文档上下文\n").append(context).append("\n");
        userSb.append("请基于以上文档内容，生成 JSON 格式的思维导图。仅输出 JSON，不要任何引导语。");
        messages.add(new UserMessage(userSb.toString()));
        return messages;
    }

    /** 解析 JSON 响应，返回 markmap + nodeData */
    private ParsedResult parseJsonResponse(String raw) {
        String jsonStr = extractJsonObject(raw);
        if (jsonStr == null) return null;
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(jsonStr);
            String markmap = root.has("markmap") ? root.get("markmap").asText() : null;
            String nodes = root.has("nodes") ? root.get("nodes").toString() : null;
            if (markmap == null || markmap.isBlank()) return null;
            return new ParsedResult(markmap, nodes);
        } catch (Exception e) {
            log.warn("思维导图 JSON 解析异常: {}", e.getMessage());
            return null;
        }
    }

    private static class ParsedResult {
        final String markmap;
        final String nodeData;
        ParsedResult(String markmap, String nodeData) { this.markmap = markmap; this.nodeData = nodeData; }
    }

    /**
     * 根据学科类型生成思维导图的结构化指引 — 引导 LLM 按学科特点组织节点层级
     * (区别于 buildSubjectRules 的出题策略，本方法聚焦知识结构)
     */
    private String buildMindMapSubjectGuide(String subjectType) {
        if (subjectType == null) subjectType = SubjectClassifier.GENERAL;
        return switch (subjectType) {
            case "ALGORITHM" -> """
                    # 学科结构指引：算法与数据结构
                    每个数据结构/算法概念的分支应按以下维度展开，而非仅罗列名称：
                    - **定义与结构**：是什么、由哪些部分组成、逻辑结构和物理结构
                    - **核心操作**：增删查改的时间复杂度，关键操作的执行步骤
                    - **典型实现**：关键代码片段或伪代码的思路（如链表插入、二叉树遍历顺序）
                    - **时间/空间复杂度**：最好、平均、最坏情况的分析
                    - **典型应用**：在哪些场景下使用，解决什么问题
                    - **对比与选型**：与同类数据结构/算法的异同（如数组 vs 链表、快排 vs 归并）

                    树形结构（二叉树、B树、堆等）的分支应体现层次遍历/遍历顺序；
                    图相关概念应区分有向/无向、带权/无权、存储方式（邻接矩阵 vs 邻接表）；
                    排序/搜索算法应体现稳定性、是否原地、适用场景等对比维度。
                    """;
            case "MATH" -> """
                    # 学科结构指引：数学
                    每个定理/概念的分支应体现：
                    - 定义与符号 → 直觉理解（几何/物理意义） → 关键公式 → 适用条件与边界 → 典型应用题型
                    注意公式间的推导关系和定理间的逻辑依赖。
                    """;
            case "PROGRAMMING" -> """
                    # 学科结构指引：程序设计
                    每个概念的分支应体现：
                    - 语法/API 定义 → 语义规则 → 典型用法示例 → 常见陷阱 → 与相似概念的对比
                    注意代码范式（OOP/FP）和设计模式的层次关系。
                    """;
            case "THEORY" -> """
                    # 学科结构指引：计算机理论
                    每个机制/协议的分支应体现：
                    - 工作原理 → 状态/流程 → 关键参数 → 性能指标 → 与其他方案的对比
                    注意协议栈的层次关系和系统组件的依赖关系。
                    """;
            default -> "";
        };
    }

    /** 拼装上下文 — 标注片段来源以实现数据溯源 */
    private String buildContextWithPages(List<EmbeddingMatch<TextSegment>> matches) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < matches.size(); i++) {
            TextSegment seg = matches.get(i).embedded();
            sb.append("【片段").append(i + 1).append("】");
            String page = seg.metadata().getString("page_number");
            if (page != null && !page.isBlank()) {
                sb.append("(页码:").append(page).append(")");
            }
            sb.append("\n").append(seg.text()).append("\n\n");
        }
        return sb.toString();
    }

    /** 清理 LLM 输出: 去除引导语, 确保以 # 开头 */
    private String cleanMarkdown(String raw) {
        String trimmed = raw.trim();
        // 定位第一个 # 标题
        int hashIdx = trimmed.indexOf("# ");
        if (hashIdx == -1) hashIdx = trimmed.indexOf("#");
        if (hashIdx > 0) {
            // 去除 # 之前的引导文字
            trimmed = trimmed.substring(hashIdx);
        }
        return trimmed;
    }

    /** 验证: 必须至少包含一个 Markdown 标题 (# 或 ## 等) */
    private boolean isValidMindMap(String markdown) {
        if (markdown == null || markdown.isBlank()) return false;
        for (String line : markdown.split("\\n")) {
            if (line.trim().matches("^#{1,6}\\s.+")) return true;
        }
        return false;
    }

    /** 从 Markdown 提取第一个 # 标题 */
    private String extractTitle(String markdown) {
        if (markdown == null) return "思维导图";
        for (String line : markdown.split("\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("# ")) {
                String title = trimmed.substring(2).replaceAll("[*`_~]", "").trim();
                return title.isEmpty() ? "思维导图" : title + " 导图";
            }
        }
        return "思维导图";
    }

    // ===== 结果封装 =====

    public static class MindMapResult {
        private final boolean success;
        private final String title;
        private final String content;
        private final String nodeData;

        private MindMapResult(boolean success, String title, String content, String nodeData) {
            this.success = success; this.title = title; this.content = content; this.nodeData = nodeData;
        }

        public static MindMapResult success(String title, String content, String nodeData) {
            return new MindMapResult(true, title, content, nodeData);
        }

        public static MindMapResult empty() {
            return new MindMapResult(false, null, null, null);
        }

        public boolean isSuccess() { return success; }
        public String getTitle() { return title; }
        public String getContent() { return content; }
        public String getNodeData() { return nodeData; }
    }
}
