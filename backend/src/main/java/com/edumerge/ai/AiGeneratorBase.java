package com.edumerge.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.ai.model.ModelContextHolder;
import com.edumerge.ai.prompt.MathFormatRules;
import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentChunk;
import com.edumerge.mapper.DocumentChunkMapper;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.store.MilvusEmbeddingStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * AI 生成器基类 — 提供 Milvus 检索、上下文拼装、JSON 提取等公共工具方法
 */
@Slf4j
public abstract class AiGeneratorBase {

    @Autowired
    protected EmbeddingModel embeddingModel;

    @Autowired
    protected MilvusEmbeddingStore embeddingStore;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected DocumentMapper documentMapper;

    @Autowired
    protected DocumentChunkMapper documentChunkMapper;

    @Value("${app.rag.similarity-threshold:0.35}")
    protected double similarityThreshold;

    /** AI 调用最大尝试次数（含首次）；仅对可重试错误生效 */
    @Value("${app.ai.retry.max-attempts:3}")
    protected int aiRetryMaxAttempts;

    /** 首次重试前的退避时长（后续每次翻倍，叠加 ±20% 抖动） */
    @Value("${app.ai.retry.initial-backoff-ms:800}")
    protected long aiRetryInitialBackoffMs;

    /** 是否对生成类调用启用 json_object 模式（供应商不兼容时可全局关闭） */
    @Value("${app.ai.json-mode.enabled:true}")
    protected boolean aiJsonModeEnabled;

    /**
     * 成本计量器（电表）。允许为空：单测里可能直接 new 生成器而不启动 Spring 容器。
     *
     * <p>放在基类而不是各生成器里，是因为 {@link #chatContent}/{@link #chatJson} 是
     * 全站模型调用的唯一网关——一处埋点即可覆盖全部生成器，且能拿到精确的 token 用量。
     */
    @Autowired(required = false)
    protected com.edumerge.quota.UsageMeter usageMeter;

    /**
     * 本生成器对应的成本归类。
     *
     * <p>子类<b>必须</b>覆写：否则成本看板会出现大量 UNKNOWN，无法回答"钱花在哪个功能上"。
     * 该值同时决定 usage_events.action 维度。
     */
    protected com.edumerge.quota.QuotaKind usageKind() {
        return com.edumerge.quota.QuotaKind.UNKNOWN;
    }

    /**
     * 采集本次调用的 token 用量并异步落库。
     *
     * <p>失败路径（{@code response == null}）tokens 记 0，但调用次数仍要记——
     * 超时/重试同样可能产生上游计费，且"失败率"本身是成本异常的信号。
     */
    private void meterUsage(ChatResponse response, String status) {
        var meter = this.usageMeter;
        if (meter == null) {
            return;
        }
        Long userId;
        try {
            userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        } catch (RuntimeException e) {
            // 匿名端点 / 后台任务无登录态：不计入个人成本
            return;
        }
        String modelName = null;
        Integer inputTokens = null;
        Integer outputTokens = null;
        if (response != null && response.metadata() != null) {
            modelName = response.metadata().modelName();
            var tokenUsage = response.metadata().tokenUsage();
            if (tokenUsage != null) {
                inputTokens = tokenUsage.inputTokenCount();
                outputTokens = tokenUsage.outputTokenCount();
            }
        }
        meter.record(userId, usageKind(), modelName, inputTokens, outputTokens, status);
    }

    /** 从 Milvus 检索指定文档的核心语义块 (生成任务不用 minScore 过滤, 直接取 top-K) */
    protected List<EmbeddingMatch<TextSegment>> retrieveTopChunks(String docUuid, int topK, String semanticQuery) {
        try {
            Embedding queryEmbedding = embeddingModel.embed(semanticQuery).content();
            EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(topK)
                    .minScore(0.0) // 生成任务不过滤, 确保能检索到文档内容
                    .filter(new IsEqualTo("document_id", docUuid))
                    .build();
            List<EmbeddingMatch<TextSegment>> matches = embeddingStore.search(request).matches();
            if (matches.isEmpty()) {
                log.warn("Milvus 检索为空, 尝试 MySQL 降级: docUuid={}", docUuid);
                return retrieveTopChunksFromMysql(docUuid, topK);
            }
            return matches;
        } catch (Exception e) {
            log.error("Milvus 检索失败, 尝试 MySQL 降级: docUuid={}, error={}", docUuid, e.getMessage());
            return retrieveTopChunksFromMysql(docUuid, topK);
        }
    }

    /** 学科空间跨文档检索: 在多份文档的向量中统一取 top-K（无需改 Milvus schema，按 document_id IN 过滤） */
    protected List<EmbeddingMatch<TextSegment>> retrieveTopChunksByDocUuids(List<String> docUuids, int topK, String semanticQuery) {
        if (docUuids == null || docUuids.isEmpty()) return List.of();
        if (docUuids.size() == 1) return retrieveTopChunks(docUuids.get(0), topK, semanticQuery);
        try {
            Embedding queryEmbedding = embeddingModel.embed(semanticQuery).content();
            EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(topK)
                    .minScore(0.0)
                    .filter(new dev.langchain4j.store.embedding.filter.comparison.IsIn("document_id", docUuids))
                    .build();
            List<EmbeddingMatch<TextSegment>> matches = embeddingStore.search(request).matches();
            if (matches.isEmpty()) {
                log.warn("Milvus 跨文档检索为空, 尝试 MySQL 降级: docUuids={}", docUuids.size());
                return retrieveTopChunksFromMysqlByDocUuids(docUuids, topK);
            }
            return matches;
        } catch (Exception e) {
            log.error("Milvus 跨文档检索失败, 尝试 MySQL 降级: docUuids={}, error={}", docUuids.size(), e.getMessage());
            return retrieveTopChunksFromMysqlByDocUuids(docUuids, topK);
        }
    }

    /** MySQL 降级兜底（跨文档）: 按文档顺序依次取各文档的前若干块，保证每份文档都有覆盖 */
    private List<EmbeddingMatch<TextSegment>> retrieveTopChunksFromMysqlByDocUuids(List<String> docUuids, int topK) {
        try {
            List<Document> docs = documentMapper.selectList(
                    new LambdaQueryWrapper<Document>().in(Document::getDocumentId, docUuids));
            if (docs.isEmpty()) { log.warn("MySQL 降级(跨文档): 文档不存在"); return List.of(); }
            // 每份文档至少取 3 块，剩余额度均分，保证跨文档覆盖
            int perDoc = Math.max(3, topK / docs.size());
            List<EmbeddingMatch<TextSegment>> result = new ArrayList<>();
            for (Document doc : docs) {
                List<DocumentChunk> chunks = documentChunkMapper.selectList(
                        new LambdaQueryWrapper<DocumentChunk>()
                                .eq(DocumentChunk::getDocumentId, doc.getId())
                                .orderByAsc(DocumentChunk::getChunkIndex)
                                .last("LIMIT " + perDoc));
                for (int i = 0; i < chunks.size(); i++) {
                    DocumentChunk chunk = chunks.get(i);
                    TextSegment seg = TextSegment.from(chunk.getContent(),
                            RetrievalMeta.markLexicalFallback(
                                    dev.langchain4j.data.document.Metadata.from("document_id", doc.getDocumentId())
                                            .put("chunk_index", String.valueOf(chunk.getChunkIndex()))));
                    result.add(new EmbeddingMatch<>(1.0 - result.size() * 0.005, doc.getDocumentId() + "_" + i, null, seg));
                }
            }
            log.warn("[检索降级] 向量检索不可用，改用词法兜底（按 chunk 顺序取块，非语义相关性）: 文档数={}, 取{}块, docUuids={}",
                    docs.size(), result.size(), docUuids);
            return result;
        } catch (Exception ex) {
            log.error("MySQL 降级(跨文档)也失败: error={}", ex.getMessage(), ex);
            return List.of();
        }
    }

    /**
     * MySQL 降级兜底: Embedding API 不可用时, 直接从 MySQL document_chunks 表取文档内容
     * 按 chunk_index 顺序取前 topK 块, 保持文档结构完整性。
     *
     * <p><b>注意</b>：返回的 score 是排序占位值，不是相关度（见 {@link RetrievalMeta}）。
     * 调用方不得把该 score 用于展示或阈值判断。
     */
    private List<EmbeddingMatch<TextSegment>> retrieveTopChunksFromMysql(String docUuid, int topK) {
        try {
            Document doc = documentMapper.selectOne(
                    new LambdaQueryWrapper<Document>().eq(Document::getDocumentId, docUuid));
            if (doc == null) { log.warn("MySQL 降级: 文档不存在 docUuid={}", docUuid); return List.of(); }

            List<DocumentChunk> chunks = documentChunkMapper.selectList(
                    new LambdaQueryWrapper<DocumentChunk>()
                            .eq(DocumentChunk::getDocumentId, doc.getId())
                            .orderByAsc(DocumentChunk::getChunkIndex)
                            .last("LIMIT " + topK));
            if (chunks.isEmpty()) { log.warn("MySQL 降级: 无切片 docId={}", doc.getId()); return List.of(); }

            List<EmbeddingMatch<TextSegment>> result = new ArrayList<>();
            for (int i = 0; i < chunks.size(); i++) {
                DocumentChunk chunk = chunks.get(i);
                TextSegment seg = TextSegment.from(chunk.getContent(),
                        RetrievalMeta.markLexicalFallback(
                                dev.langchain4j.data.document.Metadata.from("document_id", docUuid)
                                        .put("chunk_index", String.valueOf(chunk.getChunkIndex()))));
                result.add(new EmbeddingMatch<>(1.0 - i * 0.01, docUuid + "_" + i, null, seg));
            }
            log.warn("[检索降级] 向量检索不可用，改用词法兜底（按 chunk 顺序取块，非语义相关性）: docUuid={}, 取{}块",
                    docUuid, result.size());
            return result;
        } catch (Exception ex) {
            log.error("MySQL 降级也失败: docUuid={}, error={}", docUuid, ex.getMessage(), ex);
            return List.of();
        }
    }

    /** 按 chunk 范围从 MySQL 直接获取文档内容 (大纲章节选中时使用)，最多取 20 个 chunks */
    protected String buildContextFromRange(Long docId, int startChunk, int endChunk) {
        List<DocumentChunk> allChunks = documentChunkMapper.selectList(
                new LambdaQueryWrapper<DocumentChunk>()
                        .eq(DocumentChunk::getDocumentId, docId)
                        .ge(DocumentChunk::getChunkIndex, startChunk)
                        .le(DocumentChunk::getChunkIndex, endChunk)
                        .orderByAsc(DocumentChunk::getChunkIndex));
        if (allChunks.isEmpty()) return "";

        // 大范围时采样: 取前8 + 中间4 + 后8，保证覆盖首尾且不超量
        List<DocumentChunk> chunks;
        if (allChunks.size() <= 20) {
            chunks = allChunks;
        } else {
            chunks = new ArrayList<>();
            chunks.addAll(allChunks.subList(0, 8)); // 前 8
            int mid = allChunks.size() / 2;
            chunks.addAll(allChunks.subList(mid - 2, mid + 2)); // 中间 4
            chunks.addAll(allChunks.subList(allChunks.size() - 8, allChunks.size())); // 后 8
        }

        StringBuilder sb = new StringBuilder();
        int totalChars = 0;
        for (int i = 0; i < chunks.size(); i++) {
            String entry = "【片段" + (i + 1) + "】\n" + chunks.get(i).getContent() + "\n\n";
            if (totalChars + entry.length() > 15000) break;
            sb.append(entry);
            totalChars += entry.length();
        }
        log.info("按 chunk 范围获取内容: docId={}, range=[{},{}], 总块数={}, 实际取={}", docId, startChunk, endChunk, allChunks.size(), chunks.size());
        return sb.toString();
    }

    /** 拼装检索上下文 */
    protected String buildContext(List<EmbeddingMatch<TextSegment>> matches) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < matches.size(); i++) {
            sb.append("【片段").append(i + 1).append("】\n");
            sb.append(matches.get(i).embedded().text()).append("\n\n");
        }
        return sb.toString();
    }

    /** 从 LLM 响应中提取 JSON 数组 */
    protected String extractJsonArray(String raw) {
        int start = raw.indexOf('[');
        int end = raw.lastIndexOf(']');
        if (start >= 0 && end > start) return raw.substring(start, end + 1);
        return raw;
    }

    /** 从 LLM 响应中提取 JSON 对象 (支持 markdown 代码块) */
    protected String extractJsonObject(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        // 去除 markdown 代码块
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "").trim();
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) return trimmed.substring(start, end + 1);
        return null;
    }

    /** 截断过长文本以适配数据库字段 */
    protected String truncate(String text, int maxLen) {
        return text.length() > maxLen ? text.substring(0, maxLen - 3) + "..." : text;
    }

    /** 获取文档的学科类型，查不到时回退为 GENERAL */
    protected String getSubjectType(Long docId) {
        if (docId == null) return SubjectClassifier.GENERAL;
        try {
            Document doc = documentMapper.selectById(docId);
            String st = doc != null ? doc.getSubjectType() : null;
            return (st != null && !st.isBlank()) ? st : SubjectClassifier.GENERAL;
        } catch (Exception e) {
            return SubjectClassifier.GENERAL;
        }
    }

    /** 各 Generator 公共的基本规则，避免重复编写 */
    protected String buildCommonRules() {
        return """
                # 基本规则
                - 严格基于文档内容，严禁编造文档外信息
                - 使用简体中文输出；英文文档需翻译归纳，关键术语首次出现保留英文原词（如"自适应学习（adaptive learning）"）

                """ + MathFormatRules.RULES + """

                # 深度要求
                - 面向考试和深度理解，不要停留在"是什么"层面，要覆盖"为什么"和"怎么用"
                - 优先考察：原理推导、条件边界、易混淆辨析、典型应用场景、对比分析、异常/特殊情况
                - 避免生成仅靠记忆术语就能回答的浅层问题
                """;
    }

    /**
     * 根据学科类型生成针对性出题策略指令
     */
    protected String buildSubjectRules(String subjectType) {
        if (subjectType == null) subjectType = SubjectClassifier.GENERAL;
        return switch (subjectType) {
            case "ALGORITHM" -> """
                    # 学科策略：算法设计与分析
                    - 代码走读：给出代码片段，问时间复杂度、输出结果或执行过程
                    - 手动模拟：给定输入实例，要求逐步追踪算法执行（如画出递归调用栈、回溯树）
                    - 算法对比：两种算法在同一问题上的效率/适用性/时间复杂度比较
                    - 策略选择：给一个问题，问应该用哪种算法策略（贪心/DP/回溯/分治），并说明理由
                    - 边界分析：什么输入下效率最差？什么条件下算法失效？
                    - 图解优先：涉及数据结构、算法流程、递归展开等内容时，尽量使用图表或步骤示意辅助说明
                    """;
            case "MATH" -> """
                    # 学科策略：数学
                    - 公式推导：要求推导或证明某个公式/定理
                    - 计算应用：给出具体数值，要求计算求解
                    - 概念辨析：易混淆概念的严格定义区别（如连续 vs 可导、概率 vs 似然）
                    - 几何/代数直觉：公式背后的几何意义或直观理解
                    - 条件分析：定理的适用前提和不满足时的反例
                    """;
            case "PROGRAMMING" -> """
                    # 学科策略：程序设计
                    - 代码输出：给出代码片段，问运行结果
                    - 语法辨析：相似语法/API 的区别（如 == vs equals、let vs const vs var）
                    - 调试分析：给出有 bug 的代码，要求找出错误
                    - 设计选择：在特定场景下选择合适的设计模式或数据结构
                    - 概念应用：面向对象/函数式编程概念在实际代码中的体现
                    """;
            case "SCIENCE" -> """
                    # 学科策略：自然科学
                    - 原理应用：用物理/化学/生物原理解释现象
                    - 公式计算：给定条件进行定量计算
                    - 实验分析：实验步骤、变量控制、结果推断
                    - 因果推理：改变某个条件，结果如何变化
                    - 概念辨析：相似概念的区别（如速度 vs 加速度、基因型 vs 表现型）
                    """;
            case "THEORY" -> """
                    # 学科策略：计算机理论
                    - 原理辨析：相似机制的区别（如进程 vs 线程、TCP vs UDP、B+树 vs B树）
                    - 流程分析：某个过程的步骤和状态变化（如三次握手、页面置换、编译过程）
                    - 对比分析：不同方案的优劣对比（如不同调度算法、不同索引结构）
                    - 场景选择：给定需求，选择合适的技术方案并说明理由
                    - 计算题：给定参数计算结果（如寻道时间、吞吐量、缓存命中率）
                    """;
            case "MEDICAL" -> """
                    # 学科策略：医学
                    - 机制分析：疾病发病机制、药物作用机制的因果链
                    - 鉴别诊断：相似症状/疾病的鉴别要点
                    - 临床推理：给定症状和检查结果，推断诊断或治疗方案
                    - 药理对比：同类药物的作用机制、适应症、不良反应比较
                    - 病理生理：正常与病理状态的对比分析
                    """;
            case "HUMANITIES" -> """
                    # 学科策略：人文社科
                    - 案例分析：给定情境，要求运用理论分析问题
                    - 理论对比：不同理论/学派的核心观点区别
                    - 法条/政策应用：给定案例，判断适用的法条或政策
                    - 因果推理：某个决策/事件会产生什么影响
                    - 批判思考：评估某个观点的合理性，给出正反论据
                    """;
            default -> """
                    # 学科策略：通用
                    - 注重理解而非记忆，考察"为什么"和"怎么用"
                    - 优先出对比辨析、场景应用、因果推理类题目
                    """;
        };
    }

    /**
     * 根据学科类型生成笔记结构指引（区别于出题策略，聚焦知识理解与可视化）
     */
    protected String buildNoteSubjectGuide(String subjectType) {
        if (subjectType == null) subjectType = SubjectClassifier.GENERAL;
        return switch (subjectType) {
            case "ALGORITHM" -> """
                    # 学科笔记指引：算法与数据结构
                    - 侧重：算法思想、状态转移/递归推导、复杂度分析、边界条件
                    - 必须包含：核心代码逻辑的伪代码或步骤拆解、不同算法的优劣对比表格
                    - 图表建议：优先使用流程图展示算法执行分支，或使用状态图展示 DP 状态转移
                    """;
            case "MATH" -> """
                    # 学科笔记指引：数学
                    - 侧重：定理的几何/物理直觉、公式推导过程、适用前提与反例
                    - 必须包含：核心公式的变量含义拆解、定理间的逻辑依赖链
                    - 图表建议：优先使用象限图或坐标轴概念图辅助说明几何意义（若适用）
                    """;
            case "PROGRAMMING" -> """
                    # 学科笔记指引：程序设计
                    - 侧重：语法/API 的底层语义、设计模式的适用场景、常见 Bug 陷阱
                    - 必须包含：Best Practice 代码片段、反模式警告
                    - 图表建议：优先使用类图展示对象关系，或时序图展示交互流程
                    """;
            case "THEORY" -> """
                    # 学科笔记指引：计算机理论
                    - 侧重：系统机制的工作原理、状态流转、性能瓶颈与调优参数
                    - 必须包含：核心协议的握手/挥手/交互步骤、不同技术方案的选型对比
                    - 图表建议：必须使用状态图展示进程/连接状态机，或时序图展示网络交互
                    """;
            case "MEDICAL" -> """
                    # 学科笔记指引：医学
                    - 侧重：发病机制的因果链、临床表现的鉴别诊断、药物的作用靶点与不良反应
                    - 必须包含：相似疾病/症状的鉴别诊断表格、病理生理的演变过程
                    - 图表建议：优先使用流程图展示疾病发展路径或药物代谢途径
                    """;
            case "HUMANITIES" -> """
                    # 学科笔记指引：人文社科
                    - 侧重：理论的核心主张、历史背景、不同学派的争论与批判性思考
                    - 必须包含：理论在现实案例中的映射、核心概念的演进时间线
                    """;
            case "SCIENCE" -> """
                    # 学科笔记指引：自然科学
                    - 侧重：实验设计（变量控制）、微观机制、宏观现象的因果解释
                    - 必须包含：核心反应方程式/物理定律的适用条件、实验现象与结论的映射
                    """;
            default -> """
                    # 学科笔记指引：通用
                    - 侧重：核心概念的准确理解、逻辑框架的梳理、实际生活/工作中的应用
                    """;
        };
    }

    /** AI 模型调用熔断器：连续 5 次失败后开启，30 秒冷却。所有 AI 调用共享此实例。 */
    public static final CircuitBreaker AI_CIRCUIT_BREAKER = new CircuitBreaker("AI-Model", 5, 30_000);

    /**
     * 子类可覆写为专用熔断器(如幻灯片生成独立熔断), 避免单一功能连续失败熔断全部 AI 功能。
     * 默认返回全局共享实例。
     */
    protected CircuitBreaker breaker() {
        return AI_CIRCUIT_BREAKER;
    }

    /** 内容生成并行线程池 (4 线程, 仅用于分批并行 LLM 调用; 演示文稿页生成每批 4 页并行)
     *
     * <p>包 SecurityContext 代理：子线程内的模型路由（DelegatingChatModel）会回退到
     * SecurityContext 取当前用户；没有这层代理时它只能靠全局的 MODE_INHERITABLETHREADLOCAL，
     * 而那东西在复用线程上拿到的是不确定的旧身份。
     */
    private static final ExecutorService PARALLEL_EXECUTOR;
    static {
        PARALLEL_EXECUTOR = new org.springframework.security.concurrent.DelegatingSecurityContextExecutorService(
                Executors.newFixedThreadPool(4));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            PARALLEL_EXECUTOR.shutdownNow();
        }));
    }

    /** 调用内容生成模型 (带熔断保护, 走 breaker() 钩子)
     *
     * <p>失败语义：仅对<b>可重试</b>错误（429 / 5xx / 超时 / 空响应）做指数退避重试；
     * 鉴权错误、参数错误、余额不足不重试（重试只是白烧时间和 token）。
     * 熔断开启时直接抛出，不重试（熔断的意义就是快速失败）。
     */
    protected ChatResponse chatContent(ChatModel model, List<ChatMessage> messages) {
        try {
            ChatResponse response = chatWithRetry("chat",
                    () -> breaker().execute(() -> model.chat(messages)));
            meterUsage(response, "OK");
            return response;
        } catch (RuntimeException e) {
            meterUsage(null, "FAILED");
            throw e;
        }
    }

    /**
     * 调用内容生成模型并要求 JSON 输出（服务端强制 json_object 模式）。
     *
     * <p>解决问题：以往完全靠提示词要求“只输出 JSON”，再在客户端用字符串切片抠 JSON ——
     * 模型一旦加一段开场白、包一层 ```json 围栏，解析就失败，用户看到“生成失败请重试”。
     *
     * <p><b>兼容性</b>：注册表里可以配置任意 OpenAI 兼容模型，部分供应商不认
     * {@code response_format}，会返回 400；此时识别到该错误后自动回退为普通调用，
     * 行为与改造前一致（仍然走同一套提取逻辑）。可用 {@code app.ai.json-mode.enabled=false} 全局关闭。
     */
    protected ChatResponse chatJson(ChatModel model, List<ChatMessage> messages) {
        if (!aiJsonModeEnabled) {
            return chatContent(model, messages);
        }
        ChatRequest jsonRequest = ChatRequest.builder()
                .messages(messages)
                .responseFormat(ResponseFormat.JSON)
                .build();
        try {
            ChatResponse response = chatWithRetry("chat-json",
                    () -> breaker().execute(() -> model.chat(jsonRequest)));
            meterUsage(response, "OK");
            return response;
        } catch (RuntimeException e) {
            if (!isResponseFormatRejected(e)) {
                meterUsage(null, "FAILED");
                throw e;
            }
            log.warn("[JSON模式] 当前模型不接受 response_format，本次回退普通调用"
                    + "（如需全局关闭：app.ai.json-mode.enabled=false）: {}", truncateForLog(e.getMessage(), 200));
            return chatContent(model, messages);
        }
    }

    /** 带指数退避的重试执行器（仅供 AI 调用使用） */
    private ChatResponse chatWithRetry(String tag, Supplier<ChatResponse> call) {
        int maxAttempts = Math.max(1, aiRetryMaxAttempts);
        RuntimeException lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            ChatResponse response;
            try {
                response = call.get();
            } catch (CircuitBreaker.CircuitBreakerOpenException e) {
                throw e;
            } catch (RuntimeException e) {
                lastError = e;
                if (attempt >= maxAttempts || !isRetryable(e)) {
                    // 不可重试（或已用尽）直接抛原始异常，不包装、不掩盖上游信息
                    throw e;
                }
                long delay = backoffMillis(attempt);
                log.warn("[AI重试] {} 第 {}/{} 次失败，{}ms 后重试: {}",
                        tag, attempt, maxAttempts, delay, truncateForLog(e.getMessage(), 200));
                sleepQuietly(delay);
                continue;
            }

            if (!isBlankResponse(response) || attempt >= maxAttempts) {
                return response;
            }
            // 空响应通常是上游瞬时挤兑/被安全策略截断，值得再试一次；
            // 用尽后仍返回空响应（与原行为一致，由调用方决定如何报错）
            long delay = backoffMillis(attempt);
            log.warn("[AI重试] {} 第 {}/{} 次返回空内容，{}ms 后重试", tag, attempt, maxAttempts, delay);
            sleepQuietly(delay);
        }
        throw lastError != null ? lastError : new IllegalStateException("AI 调用失败");
    }

    /** 指数退避 + 抖动，避免多线程同时重试打同一供应商 */
    private long backoffMillis(int attempt) {
        long base = Math.max(1L, aiRetryInitialBackoffMs) << Math.min(attempt - 1, 5);
        long jitter = (long) (base * 0.2 * Math.random());
        return base + jitter;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean isBlankResponse(ChatResponse response) {
        return response == null
                || response.aiMessage() == null
                || response.aiMessage().text() == null
                || response.aiMessage().text().isBlank();
    }

    /**
     * 是否属于「重试可能成功」的错误。
     *
     * <p>默认不重试：鉴权失败、参数非法、余额/配额不足、内容审核 —— 这些重试百次也一样失败，
     * 只会把一次失败拖成 3 次失败并多烧掉两倍 token。
     */
    static boolean isRetryable(Throwable error) {
        return isRetryable(error, 0);
    }

    private static boolean isRetryable(Throwable error, int depth) {
        if (error == null || depth > 4) return false;
        String msg = error.getMessage() != null ? error.getMessage().toLowerCase() : "";

        // 明确不可重试
        if (msg.contains("401") || msg.contains("403") || msg.contains("unauthorized")
                || msg.contains("invalid api key") || msg.contains("invalid_api_key")
                || msg.contains("insufficient") || msg.contains("balance")
                || msg.contains("content_filter") || msg.contains("invalid_request")) {
            return false;
        }
        // 网络类异常
        if (error instanceof java.net.SocketTimeoutException
                || error instanceof java.util.concurrent.TimeoutException
                || error instanceof java.net.ConnectException
                || error instanceof java.net.SocketException) {
            return true;
        }
        // 限流 / 上游故障 / 超时文案
        if (msg.contains("429") || msg.contains("500") || msg.contains("502")
                || msg.contains("503") || msg.contains("504")
                || msg.contains("timeout") || msg.contains("timed out")
                || msg.contains("rate limit") || msg.contains("overloaded")
                || msg.contains("temporarily") || msg.contains("connection reset")
                || msg.contains("连接超时") || msg.contains("请求超时")) {
            return true;
        }
        return isRetryable(error.getCause() != error ? error.getCause() : null, depth + 1);
    }

    /** 供应商是否拒绝 response_format（用于回退 JSON 模式） */
    private static boolean isResponseFormatRejected(Throwable error) {
        Throwable cur = error;
        for (int depth = 0; cur != null && depth < 4; depth++, cur = cur.getCause() == cur ? null : cur.getCause()) {
            String msg = cur.getMessage() != null ? cur.getMessage().toLowerCase() : "";
            if (msg.contains("response_format") || msg.contains("json_object")
                    || msg.contains("json mode") || msg.contains("must contain the word")) {
                return true;
            }
            if (cur.getCause() == null) break;
        }
        return false;
    }

    private static String truncateForLog(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /**
     * 并行执行两个 LLM 生成任务，合并结果。任一失败则回退为串行。
     * @param task1 第一批生成 (如前 3 条)
     * @param task2 第二批生成 (如后 2 条)
     * @param merger 合并函数: (result1, result2) → merged
     * @return 合并后的结果
     */
    protected <T> T parallelGenerate(java.util.concurrent.Callable<T> task1,
                                      java.util.concurrent.Callable<T> task2,
                                      java.util.function.BiFunction<T, T, T> merger) {
        long start = System.currentTimeMillis();
        try {
            // 模型上下文（当前用户）不会自动跨线程传递，提交任务前显式包装
            CompletableFuture<T> f1 = CompletableFuture.supplyAsync(
                    ModelContextHolder.wrap(() -> {
                        try { return task1.call(); } catch (Exception e) { throw new RuntimeException(e); }
                    }), PARALLEL_EXECUTOR);
            CompletableFuture<T> f2 = CompletableFuture.supplyAsync(
                    ModelContextHolder.wrap(() -> {
                        try { return task2.call(); } catch (Exception e) { throw new RuntimeException(e); }
                    }), PARALLEL_EXECUTOR);
            T result = merger.apply(f1.join(), f2.join());
            log.info("并行生成完成: 耗时={}ms", System.currentTimeMillis() - start);
            return result;
        } catch (Exception e) {
            log.warn("并行生成失败, 回退串行: {}", e.getMessage());
            try {
                T r1 = task1.call();
                T r2 = task2.call();
                return merger.apply(r1, r2);
            } catch (Exception ex) {
                throw new RuntimeException("串行回退也失败", ex);
            }
        }
    }

    /**
     * 并行执行最多四个 LLM 生成任务，合并结果。任一失败则回退为串行。
     * 演示文稿页生成每批 4 页并行 (DeepSeek 4 并发实测无限流)。
     * 不足 4 个的任务传空结果 (如 () -> List.of()) 即可。
     * @param merger 合并函数: 按任务顺序的 List<T> → merged
     */
    protected <T> T parallelGenerate4(java.util.concurrent.Callable<T> task1,
                                       java.util.concurrent.Callable<T> task2,
                                       java.util.concurrent.Callable<T> task3,
                                       java.util.concurrent.Callable<T> task4,
                                       java.util.function.Function<java.util.List<T>, T> merger) {
        long start = System.currentTimeMillis();
        try {
            @SuppressWarnings("unchecked")
            CompletableFuture<T>[] futures = new CompletableFuture[4];
            java.util.concurrent.Callable<T>[] tasks = new java.util.concurrent.Callable[]{task1, task2, task3, task4};
            for (int i = 0; i < 4; i++) {
                final java.util.concurrent.Callable<T> t = tasks[i];
                futures[i] = CompletableFuture.supplyAsync(
                        ModelContextHolder.wrap(() -> {
                            try { return t.call(); } catch (Exception e) { throw new RuntimeException(e); }
                        }), PARALLEL_EXECUTOR);
            }
            java.util.List<T> results = new ArrayList<>(4);
            for (CompletableFuture<T> f : futures) results.add(f.join());
            T result = merger.apply(results);
            log.info("并行生成4完成: 耗时={}ms", System.currentTimeMillis() - start);
            return result;
        } catch (Exception e) {
            log.warn("并行生成4失败, 回退串行: {}", e.getMessage());
            try {
                java.util.List<T> results = new ArrayList<>(4);
                results.add(task1.call());
                results.add(task2.call());
                results.add(task3.call());
                results.add(task4.call());
                return merger.apply(results);
            } catch (Exception ex) {
                throw new RuntimeException("串行回退也失败", ex);
            }
        }
    }
}
