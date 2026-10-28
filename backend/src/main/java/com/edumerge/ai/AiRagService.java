package com.edumerge.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.config.RedisConfig;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Document;
import com.edumerge.entity.SectionCoverage;
import com.edumerge.enums.TutorMode;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.ConversationService;
import com.edumerge.service.FlowNoteService;
import com.edumerge.service.SectionCoverageService;
import com.edumerge.store.MilvusEmbeddingStore;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsGreaterThanOrEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsLessThanOrEqualTo;
import dev.langchain4j.store.embedding.filter.logical.And;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * AI RAG 检索增强生成服务 (架构红线: LangChain4j 调用必须隔离在 ai 包中)
 * 负责从 Milvus 检索相关文本块，拼装防幻觉 Prompt，结合对话记忆，并调用大模型生成回答
 */
@Slf4j
@Service
public class AiRagService {

    private final EmbeddingModel embeddingModel;
    private final MilvusEmbeddingStore embeddingStore;
    private final ChatModel chatLanguageModel;
    private final StreamingChatModel streamingChatLanguageModel;
    private final Function<String, ChatMemory> chatMemoryProvider;
    private final ConversationService conversationService;
    private final ChatHistoryMapper chatHistoryMapper;
    private final DocumentMapper documentMapper;
    private final FlowNoteService flowNoteService;
    private final ObjectMapper objectMapper;
    private final ExecutorService documentTaskExecutor;
    private final PedagogyPolicy pedagogyPolicy;

    /**
     * 成本计量器（电表）。
     *
     * <p>本类不继承 {@code AiGeneratorBase}（延迟敏感、已有降级分支），所以基类那套
     * 自动埋点覆盖不到这里——而对话恰恰是调用频次最高的动作。不在这里手动补，
     * 成本看板就会漏掉绝大部分真实花费：AI 端点照扣 credits，账上却看不到消耗。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.edumerge.quota.UsageMeter usageMeter;
    private final SectionCoverageService sectionCoverageService;
    private final RedisConfig.RedisCache redisCache;

    // FlowNote 自动提取：每 5 轮对话触发一次 (已持久化到 conversations.exchange_count)

    @Value("${app.rag.top-k:5}")
    private int topK;

    @Value("${app.rag.similarity-threshold:0.35}")
    private double similarityThreshold;

    @Value("${app.rag.query-rewrite.enabled:true}")
    private boolean queryRewriteEnabled;

    @Value("${app.rag.multi-query.enabled:true}")
    private boolean multiQueryEnabled;

    @Value("${app.rag.multi-query.count:2}")
    private int multiQueryCount;

    @Value("${app.rag.relevance-filter.enabled:true}")
    private boolean relevanceFilterEnabled;

    @Value("${app.rag.relevance-filter.min-relevance:0.4}")
    private double minRelevance;

    @Value("${app.rag.fast-path.enabled:true}")
    private boolean fastPathEnabled;

    @Value("${app.rag.fast-path.max-length:20}")
    private int fastPathMaxLength;

    @Value("${app.rag.fast-path.high-confidence-threshold:0.7}")
    private double fastPathHighConfidence;

    @Value("${app.rag.retrieve-cache-ttl-seconds:120}")
    private int cacheTtlSeconds;

    public record RetrievalTiming(long rewriteMs, long searchMs, long filterMs, long totalMs) {}

    /** 缓存存储的简化检索结果 */
    public record CachedMatch(String text, double score, String documentId, int chunkIndex) {}

    private final ThreadLocal<RetrievalTiming> lastRetrievalTiming = new ThreadLocal<>();

    public RetrievalTiming getLastRetrievalTiming() {
        RetrievalTiming t = lastRetrievalTiming.get();
        lastRetrievalTiming.remove();
        return t;
    }

    private static final Set<String> MULTI_PART_INDICATORS = Set.of(
            "和", "与", "比较", "区别", "对比", "异同", "以及", "还有", "另外"
    );

    @Autowired
    public AiRagService(EmbeddingModel embeddingModel,
                        MilvusEmbeddingStore embeddingStore,
                        ChatModel chatLanguageModel,
                        StreamingChatModel streamingChatLanguageModel,
                        @Qualifier("chatMemoryProvider") Function<String, ChatMemory> chatMemoryProvider,
                        ConversationService conversationService,
                        ChatHistoryMapper chatHistoryMapper,
                        DocumentMapper documentMapper,
                        FlowNoteService flowNoteService,
                        ObjectMapper objectMapper,
                        @Qualifier("documentTaskExecutor") ExecutorService documentTaskExecutor,
                        PedagogyPolicy pedagogyPolicy,
                        SectionCoverageService sectionCoverageService,
                        RedisConfig.RedisCache redisCache) {
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.chatLanguageModel = chatLanguageModel;
        this.streamingChatLanguageModel = streamingChatLanguageModel;
        this.chatMemoryProvider = chatMemoryProvider;
        this.conversationService = conversationService;
        this.chatHistoryMapper = chatHistoryMapper;
        this.documentMapper = documentMapper;
        this.flowNoteService = flowNoteService;
        this.objectMapper = objectMapper;
        this.documentTaskExecutor = documentTaskExecutor;
        this.pedagogyPolicy = pedagogyPolicy;
        this.sectionCoverageService = sectionCoverageService;
        this.redisCache = redisCache;
    }

    /** 同步 RAG 对话 — 带上下文记忆 */
    public AiRagResult chat(String userMessage, String documentId, String sessionId) {
        return chat(userMessage, documentId, sessionId, null, null);
    }

    /** 同步 RAG 对话 — 带上下文记忆 + 活动上下文 */
    public AiRagResult chat(String userMessage, String documentId, String sessionId,
                             Long docId, String activityType) {
        return chat(userMessage, documentId, sessionId, docId, activityType, null);
    }

    /** 同步 RAG 对话 — 带上下文记忆 + 活动上下文 + 步骤上下文 */
    public AiRagResult chat(String userMessage, String documentId, String sessionId,
                             Long docId, String activityType, String contextHint) {
        // 范围防御：聊天检索必须限定到具体文档（全局检索无授权入口，见 retrieveMatchesByDocUuids）
        if (documentId == null || documentId.isBlank()) {
            throw new com.edumerge.common.exception.BusinessException("请先选择文档或学科后再开始对话");
        }
        try {
            log.info("开始 RAG 流程: 问题='{}', 文档ID='{}', activityType='{}', contextHint='{}'",
                    userMessage, documentId, activityType, contextHint);
            List<EmbeddingMatch<TextSegment>> matches = retrieveMatches(userMessage, documentId, null);
            if (matches.isEmpty()) {
                return AiRagResult.empty("未在知识库中找到相关内容，无法回答该问题。");
            }

            String context = buildContext(matches);
            List<SourceReference> sources = buildSources(matches);

            // 加载对话记忆 + 拼装消息列表: System → Past Messages → Current User
            ChatMemory memory = chatMemoryProvider.apply(sessionId != null ? sessionId : "");
            List<ChatMessage> messages = buildMessagesWithMemory(userMessage, context, contextHint, memory);

            log.info("调用大模型生成回答 (记忆条数={})...", memory.messages().size());
            ChatResponse response = AiGeneratorBase.AI_CIRCUIT_BREAKER.execute(() -> chatLanguageModel.chat(messages));
            meterChat(response, currentUserIdQuietly(), "OK");
            String answer = response.aiMessage().text();

            // 提取 token 用量
            Integer tokensUsed = null;
            if (response.metadata() != null && response.metadata().tokenUsage() != null) {
                tokensUsed = (int) response.metadata().tokenUsage().totalTokenCount();
            }

            // 直接持久化 (绕过 LangChain4j 0.28.0 ChatMemory.add 消息丢失 bug)
            saveExchange(sessionId, documentId, docId, userMessage, answer, activityType, matches.size(), tokensUsed);

            log.info("RAG 回答生成完成, 长度: {} 字符", answer.length());
            return AiRagResult.success(answer, sources);
        } catch (Exception e) {
            log.error("RAG 流程异常: {}", e.getMessage(), e);
            throw new RuntimeException("RAG 对话处理失败: " + e.getMessage(), e);
        }
    }

    /** 流式 RAG 对话 — 带上下文记忆 */
    public List<EmbeddingMatch<TextSegment>> chatStream(String userMessage, String documentId,
                                                         String sessionId,
                                                         StreamingChatResponseHandler handler) {
        return chatStream(userMessage, documentId, sessionId, null, null, handler);
    }

    /** 流式 RAG 对话 — 带上下文记忆 + 活动上下文 */
    public List<EmbeddingMatch<TextSegment>> chatStream(String userMessage, String documentId,
                                                         String sessionId,
                                                         Long docId, String activityType,
                                                         StreamingChatResponseHandler handler) {
        return chatStream(userMessage, documentId, sessionId, docId, activityType, null, handler);
    }

    /** 流式 RAG 对话 — 带上下文记忆 + 活动上下文 + 步骤上下文 */
    public List<EmbeddingMatch<TextSegment>> chatStream(String userMessage, String documentId,
                                                         String sessionId,
                                                         Long docId, String activityType,
                                                         String contextHint,
                                                         StreamingChatResponseHandler handler) {
        return chatStream(userMessage, documentId, sessionId, docId, activityType, contextHint, handler, null);
    }

    /** 流式 RAG 对话 — 带上下文记忆 + 活动上下文 + 步骤上下文 + matches 回传 */
    public List<EmbeddingMatch<TextSegment>> chatStream(String userMessage, String documentId,
                                                         String sessionId,
                                                         Long docId, String activityType,
                                                         String contextHint,
                                                         StreamingChatResponseHandler handler,
                                                         AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesOut) {
        return chatStream(userMessage, documentId, sessionId, docId, activityType, contextHint,
                handler, matchesOut, TutorMode.EXPLAIN, null);
    }

    /** 流式 RAG 对话 — 完整版：支持导师模式 + 章节聚焦 */
    public List<EmbeddingMatch<TextSegment>> chatStream(String userMessage, String documentId,
                                                         String sessionId,
                                                         Long docId, String activityType,
                                                         String contextHint,
                                                         StreamingChatResponseHandler handler,
                                                         AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesOut,
                                                         TutorMode mode, String sectionId) {
        // 范围防御：单文档流式对话必须携带 documentId（学科对话走 chatStreamForSubject 的非空列表）
        if (documentId == null || documentId.isBlank()) {
            throw new com.edumerge.common.exception.BusinessException("请先选择文档或学科后再开始对话");
        }
        List<String> uuids = List.of(documentId);
        return chatStreamInternal(userMessage, uuids, documentId, sessionId, docId, activityType,
                contextHint, handler, matchesOut, mode, sectionId);
    }

    /**
     * 学科空间跨文档流式对话：检索范围=学科全部文档向量。
     * 历史记录的 document_id 存 "subject:{id}" 标记，不归属单一文档。
     */
    public List<EmbeddingMatch<TextSegment>> chatStreamForSubject(String userMessage, List<String> docUuids,
                                                         Long subjectId,
                                                         String sessionId, String activityType,
                                                         String contextHint,
                                                         StreamingChatResponseHandler handler,
                                                         AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesOut,
                                                         TutorMode mode) {
        return chatStreamInternal(userMessage, docUuids, "subject:" + subjectId, sessionId, null,
                activityType, contextHint, handler, matchesOut, mode, null);
    }

    private List<EmbeddingMatch<TextSegment>> chatStreamInternal(String userMessage, List<String> docUuids,
                                                         String historyDocumentId,
                                                         String sessionId,
                                                         Long docId, String activityType,
                                                         String contextHint,
                                                         StreamingChatResponseHandler handler,
                                                         AtomicReference<List<EmbeddingMatch<TextSegment>>> matchesOut,
                                                         TutorMode mode, String sectionId) {
        List<EmbeddingMatch<TextSegment>> matches;
        try {
            matches = retrieveMatchesByDocUuids(userMessage, docUuids, sectionId);
        } catch (Exception e) {
            log.error("流式 RAG 检索异常: {}", e.getMessage(), e);
            String errorMsg = "检索失败: " + e.getMessage();
            handler.onPartialResponse(errorMsg);
            handler.onCompleteResponse(null);
            saveExchange(sessionId, historyDocumentId, docId, userMessage, errorMsg, activityType, 0, null,
                    mode != null ? mode.name() : null, sectionId);
            return List.of();
        }
        log.info("流式 RAG: 检索到 {} 个块, activityType={}, contextHint={}", matches.size(), activityType, contextHint);

        // 回传 matches 给调用方（在 handler 回调前设好，避免竞态）
        if (matchesOut != null) matchesOut.set(matches);

        ChatMemory memory = chatMemoryProvider.apply(sessionId != null ? sessionId : "");

        if (matches.isEmpty()) {
            String fallback = "在该材料中未找到相关内容。\n\n可以试试：\n"
                    + "1. 换个角度或更具体的关键词提问；\n"
                    + "2. 确认文档已处理完成（侧栏状态为「已完成」）；\n"
                    + "3. 若内容在另一份讲义中，切换到对应文档后再问。";
            handler.onPartialResponse(fallback);
            handler.onCompleteResponse(null);
            saveExchange(sessionId, historyDocumentId, docId, userMessage, fallback, activityType, 0, null,
                    mode != null ? mode.name() : null, sectionId);
            return matches;
        }

        List<ChatMessage> messages = buildMessagesWithMemory(userMessage, buildContext(matches), contextHint, memory, mode);

        // 流式 handler 包装
        final String finalDocId = historyDocumentId;
        final Long finalDocId2 = docId;
        final String finalActivityType = activityType;
        final int finalRetrievedCount = matches.size();
        final String finalMode = mode != null ? mode.name() : null;
        final String finalSectionId = sectionId;
        // 捕获当前线程的 SecurityContext（来自控制器的 CompletableFuture 线程），
        // 因为 onComplete/onError 由 LLM 提供商的线程调用，不继承 ThreadLocal
        final SecurityContext securityContext =
                SecurityContextHolder.getContext();
        StringBuilder fullAnswer = new StringBuilder();
        StreamingChatResponseHandler wrappedHandler = new StreamingChatResponseHandler() {
            @Override
            public void onPartialResponse(String token) {
                fullAnswer.append(token);
                handler.onPartialResponse(token);
            }
            @Override
            public void onCompleteResponse(ChatResponse response) {
                SecurityContextHolder.setContext(securityContext);
                try {
                    log.info("流式生成完成, 持久化: sessionId={}, answerLen={}", sessionId, fullAnswer.length());
                    handler.onCompleteResponse(response);
                    // 成本埋点：SecurityContext 已在上方恢复，故此处能取到当前用户
                    meterChat(response, currentUserIdQuietly(), "OK");
                    Integer tokensUsed = null;
                    if (response != null && response.metadata() != null && response.metadata().tokenUsage() != null) {
                        tokensUsed = (int) response.metadata().tokenUsage().totalTokenCount();
                    }
                    saveExchange(sessionId, finalDocId, finalDocId2, userMessage, fullAnswer.toString(), finalActivityType, finalRetrievedCount, tokensUsed, finalMode, finalSectionId);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }
            @Override
            public void onError(Throwable error) {
                SecurityContextHolder.setContext(securityContext);
                try {
                    log.error("流式生成错误: sessionId={}, error={}", sessionId, error.getMessage(), error);
                    handler.onError(error);
                    saveExchange(sessionId, finalDocId, finalDocId2, userMessage, "生成失败: " + error.getMessage(), finalActivityType, finalRetrievedCount, null, finalMode, finalSectionId);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }
        };

        streamingChatLanguageModel.chat(messages, wrappedHandler);
        return matches;
    }

    /** 从 Milvus 检索匹配的文本块 — 增强管线: 查询改写 → 多查询检索 → 相关性过滤 */
    public List<EmbeddingMatch<TextSegment>> retrieveMatches(String userMessage, String documentId, String sectionId) {
        return retrieveMatchesByDocUuids(userMessage,
                (documentId != null && !documentId.isBlank()) ? List.of(documentId) : null, sectionId);
    }

    /** 学科空间跨文档检索入口（多 document_id IN 过滤，与单文档共用同一管线） */
    public List<EmbeddingMatch<TextSegment>> retrieveMatchesByDocUuids(String userMessage, List<String> docUuids, String sectionId) {
        // 范围防御：空/无范围一律拒绝，杜绝"缺省范围 → 全库检索"的越权回退。
        // 历史上 null 会落入 scopeKey="global" 的无过滤全库检索（缓存注释所谓"上游 verifyOwnership 兜底"
        // 在四字段全空请求时恰好缺席）。系统没有显式授权的全局检索入口；如未来需要（如管理员跨库），
        // 必须新增显式参数与角色校验，而不是复用"缺省即全局"。
        if (docUuids == null || docUuids.isEmpty()) {
            throw new com.edumerge.common.exception.BusinessException("检索必须限定文档或学科范围，已拒绝全库检索");
        }
        long totalStart = System.currentTimeMillis();

        // ── 检索缓存: 同用户 + 同范围 + 同 query → 秒回 ──
        // key 携带 userId: 消除跨用户共享缓存面（此前仅依赖上游 verifyOwnership 兜底）
        String userKey;
        try {
            userKey = String.valueOf(SecurityUtils.getCurrentUserId());
        } catch (Exception e) {
            userKey = "anon"; // 无安全上下文（后台任务）时退化为共享，与历史行为一致
        }
        String scopeKey = String.join(",", docUuids);
        String cacheKey = "rag:cache:" + userKey + ":" + scopeKey + ":" + hashQuery(userMessage);
        try {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> cached = (List<Map<String, Object>>) redisCache.get(cacheKey);
            if (cached != null && !cached.isEmpty()) {
                log.info("RAG cache hit: key={}, matches={}", cacheKey, cached.size());
                List<EmbeddingMatch<TextSegment>> matches = new ArrayList<>();
                for (Map<String, Object> m : cached) {
                    matches.add(rehydrateMatch(m));
                }
                long totalMsCache = System.currentTimeMillis() - totalStart;
                lastRetrievalTiming.set(new RetrievalTiming(0, totalMsCache, 0, totalMsCache));
                return matches;
            }
        } catch (Exception e) {
            log.debug("RAG cache read 失败 (忽略): {}", e.getMessage());
        }

        final Filter finalFilter = buildCombinedFilter(docUuids, sectionId);

        // 步骤 1+2: 查询改写 + 变体生成 (合并为单次 LLM 调用减少延迟)
        long rewriteStart = System.currentTimeMillis();
        List<String> queries;
        if (queryRewriteEnabled || multiQueryEnabled) {
            queries = expandQuery(userMessage, multiQueryEnabled ? multiQueryCount : 1);
        } else {
            queries = List.of(userMessage);
        }
        String searchQuery = queries.get(0);
        long rewriteMs = System.currentTimeMillis() - rewriteStart;

        // Parent-child: 用更大窗口检索，后续从窗口中选择邻居块
        int fetchK = topK * 3;

        // 步骤 3: 并行嵌入 + 检索, 合并去重
        long searchStart = System.currentTimeMillis();
        List<List<EmbeddingMatch<TextSegment>>> allResults;
        if (queries.size() > 1) {
            List<CompletableFuture<List<EmbeddingMatch<TextSegment>>>> futures = new ArrayList<>();
            for (String q : queries) {
                futures.add(CompletableFuture.supplyAsync(
                        () -> searchMilvus(q, finalFilter, fetchK), documentTaskExecutor));
            }
            allResults = new ArrayList<>();
            for (var f : futures) {
                try { allResults.add(f.get()); } catch (Exception e) { log.warn("并行检索异常: {}", e.getMessage()); }
            }
        } else {
            allResults = List.of(searchMilvus(queries.get(0), finalFilter, fetchK));
        }

        List<EmbeddingMatch<TextSegment>> allMatches = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (List<EmbeddingMatch<TextSegment>> qMatches : allResults) {
            for (EmbeddingMatch<TextSegment> m : qMatches) {
                TextSegment seg = m.embedded();
                String key = seg.metadata().getString("document_id") + ":" + seg.metadata().getInteger("chunk_index");
                if (seen.add(key)) {
                    allMatches.add(m);
                }
            }
        }

        // 按 score 降序排列
        allMatches.sort((a, b) -> Double.compare(b.score(), a.score()));
        // 取 top-K 作为主结果
        List<EmbeddingMatch<TextSegment>> topMatches;
        if (allMatches.size() > topK) {
            topMatches = new ArrayList<>(allMatches.subList(0, topK));
        } else {
            topMatches = new ArrayList<>(allMatches);
        }

        // Parent-child 扩展: 将 top-K 块的 ±1 邻居也加入（如果在大集合中且尚未包含）
        for (EmbeddingMatch<TextSegment> m : topMatches) {
            TextSegment seg = m.embedded();
            String docId = seg.metadata().getString("document_id");
            int ci = seg.metadata().getInteger("chunk_index");
            for (int delta = -1; delta <= 1; delta += 2) { // -1, +1
                if (delta == 0) continue;
                String neighborKey = docId + ":" + (ci + delta);
                if (!seen.contains(neighborKey)) {
                    // 扫描剩余结果查找邻居
                    for (EmbeddingMatch<TextSegment> candidate : allMatches) {
                        TextSegment cSeg = candidate.embedded();
                        String cKey = cSeg.metadata().getString("document_id") + ":"
                                + cSeg.metadata().getInteger("chunk_index");
                        if (cKey.equals(neighborKey)) {
                            topMatches.add(candidate);
                            seen.add(neighborKey);
                            break;
                        }
                    }
                }
            }
        }
        allMatches = topMatches;
        long searchMs = System.currentTimeMillis() - searchStart;

        // 步骤 4: 相关性过滤 (快速路径可跳过)
        long filterMs = 0;
        if (shouldFilter(userMessage, allMatches)) {
            long filterStart = System.currentTimeMillis();
            allMatches = filterByRelevance(userMessage, allMatches);
            filterMs = System.currentTimeMillis() - filterStart;
        }

        long totalMs = System.currentTimeMillis() - totalStart;
        lastRetrievalTiming.set(new RetrievalTiming(rewriteMs, searchMs, filterMs, totalMs));
        log.info("RAG检索管线: query='{}', variants={}, matches={}, rewrite_ms={}, search_ms={}, filter_ms={}, total_ms={}",
                truncateForLog(searchQuery), queries.size(), allMatches.size(), rewriteMs, searchMs, filterMs, totalMs);

        // ── 写入缓存 (非空且有效结果) ──
        if (!allMatches.isEmpty() && cacheTtlSeconds > 0) {
            try {
                List<Map<String, Object>> cachePayload = new ArrayList<>();
                for (EmbeddingMatch<TextSegment> m : allMatches) {
                    cachePayload.add(Map.of(
                            "text", m.embedded().text(),
                            "score", m.score(),
                            "documentId", m.embedded().metadata().getString("document_id"),
                            "chunkIndex", m.embedded().metadata().getInteger("chunk_index")
                    ));
                }
                redisCache.set(cacheKey, cachePayload, cacheTtlSeconds, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.debug("RAG cache write 失败 (忽略): {}", e.getMessage());
            }
        }

        return allMatches;
    }

    private boolean shouldFilter(String userMessage, List<EmbeddingMatch<TextSegment>> matches) {
        if (!relevanceFilterEnabled || matches.size() <= 1) return false;
        if (!fastPathEnabled) return true;
        boolean allHighConfidence = matches.stream().allMatch(m -> m.score() >= fastPathHighConfidence);
        if (allHighConfidence) {
            log.info("快速路径: 所有片段 score >= {}, 跳过相关性过滤", fastPathHighConfidence);
            return false;
        }
        if (isSimpleQuestion(userMessage)) {
            log.info("快速路径: 简单问题 (len={}), 跳过相关性过滤", userMessage.length());
            return false;
        }
        return true;
    }

    private boolean isSimpleQuestion(String q) {
        if (q == null || q.length() > fastPathMaxLength) return false;
        for (String indicator : MULTI_PART_INDICATORS) {
            if (q.contains(indicator)) return false;
        }
        return true;
    }

    /** Milvus 单次向量检索 (带阈值回退) */
    private List<EmbeddingMatch<TextSegment>> searchMilvus(String query, Filter docFilter, int k) {
        Embedding queryEmbedding = embeddingModel.embed(query).content();
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(k)
                .minScore(similarityThreshold)
                .filter(docFilter)
                .build();
        List<EmbeddingMatch<TextSegment>> matches = embeddingStore.search(request).matches();

        if (matches.isEmpty() && similarityThreshold > 0) {
            log.debug("阈值 {} 无匹配, 降阈值回退: query='{}'", similarityThreshold, truncateForLog(query));
            request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(k)
                    .minScore(0.0)
                    .filter(docFilter)
                    .build();
            matches = embeddingStore.search(request).matches();
        }
        return matches;
    }

    /**
     * 用 LLM 一次性完成查询改写 + 变体生成 (单次调用减少延迟)
     * 返回列表: 第 0 个为改写后的主查询, 后续为变体
     */
    private List<String> expandQuery(String userMessage, int totalCount) {
        try {
            String prompt = totalCount <= 1
                    ? """
                    你是搜索查询优化器。将用户问题改写为更适合向量语义检索的形式。
                    规则: 保留原意但更精确；去除口语化表达(如"帮我""能不能""讲讲")；补充可推断的同义术语；已是精确技术问题则原样返回。仅输出改写结果，不解释。

                    用户问题: %s""".formatted(userMessage)
                    : """
                    你是搜索查询优化器。请完成两件事:
                    1. 将用户问题改写为更适合向量语义检索的形式 (主查询)
                    2. 再生成 %d 个语义等价但表述不同的变体

                    规则: 第一行为主查询，后续行为变体；保持原意但换用不同术语/句式；覆盖同义词和上位/下位概念。每行一个查询，不编号不解释。

                    用户问题: %s""".formatted(totalCount - 1, userMessage);

            ChatResponse response = AiGeneratorBase.AI_CIRCUIT_BREAKER.execute(() -> chatLanguageModel.chat(new UserMessage(prompt)));
            if (response == null || response.aiMessage() == null || response.aiMessage().text() == null) {
                return List.of(userMessage);
            }
            String text = response.aiMessage().text().trim();
            String[] lines = text.split("\n");
            List<String> queries = new ArrayList<>();
            for (String line : lines) {
                String q = line.trim().replaceAll("^\\d+[.、)\\s]+", "");
                if (!q.isEmpty() && queries.size() < totalCount) {
                    queries.add(q);
                }
            }
            if (queries.isEmpty()) queries.add(userMessage);
            while (queries.size() < totalCount) queries.add(userMessage);
            log.info("查询扩展: 原始='{}', 生成{}个查询", truncateForLog(userMessage), queries.size());
            return queries;
        } catch (Exception e) {
            log.warn("查询扩展失败, 使用原始查询: {}", e.getMessage());
            return List.of(userMessage);
        }
    }

    /** 用 LLM 对检索结果进行相关性评分，过滤低质量片段 */
    private List<EmbeddingMatch<TextSegment>> filterByRelevance(String userMessage,
                                                                  List<EmbeddingMatch<TextSegment>> matches) {
        try {
            // 构建片段列表供 LLM 评分
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < matches.size(); i++) {
                String text = matches.get(i).embedded().text();
                sb.append("[片段%d] %s\n\n".formatted(i + 1, truncate(text, 300)));
            }

            String prompt = """
                    你是相关性评分器。给定用户问题和若干文档片段，为每个片段评分(0-1)。
                    评分标准: 0=完全无关, 0.3=边缘相关, 0.5=部分相关, 0.7=相关, 1.0=高度相关。

                    用户问题: %s

                    片段列表:
                    %s
                    仅输出JSON数组，格式: [{"id":1,"score":0.8},{"id":2,"score":0.3},...]""".formatted(userMessage, sb);

            ChatResponse response = AiGeneratorBase.AI_CIRCUIT_BREAKER.execute(() -> chatLanguageModel.chat(new UserMessage(prompt)));
            if (response == null || response.aiMessage() == null || response.aiMessage().text() == null) {
                log.warn("相关性过滤: LLM 返回空响应, 保留原始结果");
                return matches;
            }
            String json = extractJsonArray(response.aiMessage().text());

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> scores = objectMapper.readValue(json,
                    new TypeReference<List<Map<String, Object>>>() {});

            // 按原始顺序收集通过阈值的片段 ID (去重, 保持 embedding score 排序)
            Set<Integer> usedIds = new HashSet<>();
            List<EmbeddingMatch<TextSegment>> filtered = new ArrayList<>();
            for (Map<String, Object> item : scores) {
                int id = item.get("id") instanceof Number ? ((Number) item.get("id")).intValue() : 0;
                double score = item.get("score") instanceof Number ? ((Number) item.get("score")).doubleValue() : 0;
                if (id >= 1 && id <= matches.size() && score >= minRelevance && usedIds.add(id)) {
                    filtered.add(matches.get(id - 1));
                }
            }

            if (filtered.isEmpty()) {
                log.info("相关性过滤: 所有片段均低于阈值 {}, 保留全部 {} 个", minRelevance, matches.size());
                return matches;
            }
            log.info("相关性过滤: {} -> {} 个片段 (阈值={})", matches.size(), filtered.size(), minRelevance);
            return filtered;
        } catch (Exception e) {
            log.warn("相关性过滤失败, 保留原始结果: {}", e.getMessage());
            return matches;
        }
    }

    /** 获取流式模型 (供外部直接调用) */
    public StreamingChatModel getStreamingModel() { return streamingChatLanguageModel; }

    private String truncate(String text, int maxLen) {
        return text != null && text.length() > maxLen ? text.substring(0, maxLen - 3) + "..." : text;
    }

    private String truncateForLog(String text) {
        return text != null && text.length() > 60 ? text.substring(0, 60) + "..." : text;
    }

    private String extractJsonArray(String raw) {
        int start = raw.indexOf('[');
        int end = raw.lastIndexOf(']');
        if (start >= 0 && end > start) return raw.substring(start, end + 1);
        return raw;
    }

    /** 直接持久化一轮对话 (绕过 LangChain4j 0.28.0 ChatMemory.add 消息丢失 bug) */
    private void saveExchange(String sessionId, String documentId, Long docId,
                               String userMessage, String aiResponse, String activityType,
                               int retrievedCount, Integer tokensUsed) {
        saveExchange(sessionId, documentId, docId, userMessage, aiResponse, activityType,
                retrievedCount, tokensUsed, null, null);
    }

    private void saveExchange(String sessionId, String documentId, Long docId,
                               String userMessage, String aiResponse, String activityType,
                               int retrievedCount, Integer tokensUsed,
                               String mode, String sectionId) {
        if (sessionId == null || sessionId.isBlank()) return;
        try {
            Long userId = SecurityUtils.getCurrentUserId();
            String title = userMessage.length() > 40 ? userMessage.substring(0, 40) + "..." : userMessage;
            log.info("saveExchange: sessionId={}, docId={}, userId={}, msgLen={}, activityType={}, retrievedCount={}, tokensUsed={}, mode={}",
                    sessionId, docId, userId, userMessage.length(), activityType, retrievedCount, tokensUsed, mode);
            conversationService.ensure(sessionId, userId, title, docId, documentId);
            ChatHistory record = ChatHistory.builder()
                    .userId(userId).sessionId(sessionId)
                    .query(userMessage).response(aiResponse)
                    .retrievedDocuments(retrievedCount).tokensUsed(tokensUsed).deleted(0)
                    .activityType(activityType)
                    .mode(mode).sectionId(sectionId)
                    .build();
            chatHistoryMapper.insert(record);
            log.info("对话已持久化: sessionId={}, id={}, activityType={}, tokensUsed={}", sessionId, record.getId(), activityType, tokensUsed);

            // FlowNote 自动提取: 每5轮对话触发一次 (DB 持久化计数)
            tryAutoExtractFlowNote(sessionId, userId, documentId, docId);
        } catch (Exception e) {
            log.error("对话持久化失败: sessionId={}, error={}", sessionId, e.getMessage(), e);
        }
    }

    /** FlowNote 自动提取：每积累 5 轮对话，AI 自动提取学习要点 */
    private void tryAutoExtractFlowNote(String sessionId, Long userId, String documentId,
                                         Long docId) {
        try {
            int count = conversationService.incrementExchangeCount(sessionId);
            if (count % 5 != 0) return;

            // 优先用 docId（数据库主键）查找文档，回退到 documentId (Milvus UUID)
            Document doc = null;
            if (docId != null) {
                doc = documentMapper.selectById(docId);
            } else if (documentId != null && !documentId.isBlank()) {
                doc = documentMapper.selectOne(
                        new LambdaQueryWrapper<Document>()
                                .eq(Document::getDocumentId, documentId));
            }
            if (doc == null || doc.getId() == null) return;

            flowNoteService.extractFromChat(doc.getId(), doc.getDocumentId(), userId, sessionId, 10);
            log.info("FlowNote 自动提取触发: sessionId={}, docId={}, exchangeCount={}", sessionId, doc.getId(), count);
        } catch (Exception e) {
            log.debug("FlowNote 自动提取跳过: {}", e.getMessage());
        }
    }

    /** 拼接检索到的文本块作为上下文 */
    public String buildContext(List<EmbeddingMatch<TextSegment>> matches) {
        if (matches.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < matches.size(); i++) {
            sb.append("【段落").append(i + 1).append("】\n");
            sb.append(matches.get(i).embedded().text()).append("\n\n");
        }
        return sb.toString();
    }

    /** 拼装: System Prompt (静态指令) + 历史对话记忆 + 当前用户问题 (含动态上下文) */
    public List<ChatMessage> buildMessagesWithMemory(String userQuestion, String context,
                                                      String stepContext, ChatMemory memory) {
        return buildMessagesWithMemory(userQuestion, context, stepContext, memory, TutorMode.EXPLAIN);
    }

    public List<ChatMessage> buildMessagesWithMemory(String userQuestion, String context,
                                                      String stepContext, ChatMemory memory,
                                                      TutorMode mode) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(buildSystemMessage(context, mode));
        for (ChatMessage m : memory.messages()) {
            if (!(m instanceof SystemMessage)) {
                messages.add(m);
            }
        }
        StringBuilder userSb = new StringBuilder();
        if (!context.isBlank()) {
            userSb.append("# 参考文档\n").append(context).append("\n");
        }
        if (stepContext != null && !stepContext.isBlank()) {
            userSb.append("# 用户当前活动上下文\n").append(stepContext).append("\n");
            userSb.append("请结合此上下文理解用户的问题。如果用户使用「这个」、「这里」、「刚才那个」等指示代词，请根据上述活动上下文推断其所指。\n\n");
        }
        userSb.append(userQuestion);
        messages.add(new UserMessage(userSb.toString()));
        return messages;
    }

    /** 构建 System Prompt — 仅静态指令（不包含动态上下文，最大化 prefix cache 命中率） */
    public SystemMessage buildSystemMessage(String context) {
        return buildSystemMessage(context, TutorMode.EXPLAIN);
    }

    public SystemMessage buildSystemMessage(String context, TutorMode mode) {
        String prompt = pedagogyPolicy.systemPromptFor(mode, !context.isBlank());
        return new SystemMessage(prompt);
    }

    /** 组合文档过滤 + 章节过滤 */
    private Filter buildCombinedFilter(List<String> docUuids, String sectionId) {
        Filter docFilter = buildDocumentFilter(docUuids);
        Filter chunkFilter = buildSectionChunkFilter(sectionId);
        if (chunkFilter != null) {
            return docFilter != null ? new And(docFilter, chunkFilter) : chunkFilter;
        }
        return docFilter;
    }

    /** 查询哈希 — 用于缓存 key */
    private String hashQuery(String query) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(query.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(query.hashCode());
        }
    }

    /** 从缓存重建 EmbeddingMatch */
    @SuppressWarnings("unchecked")
    private EmbeddingMatch<TextSegment> rehydrateMatch(Map<String, Object> m) {
        String text = (String) m.get("text");
        double score = m.get("score") instanceof Number n ? n.doubleValue() : 0;
        Metadata metadata = new Metadata();
        metadata.put("document_id", String.valueOf(m.getOrDefault("documentId", "")));
        metadata.put("chunk_index", m.get("chunkIndex") instanceof Number n ? n.intValue() : 0);
        TextSegment segment = TextSegment.from(text, metadata);
        String id = String.valueOf(m.getOrDefault("documentId", "")) + "_" + m.getOrDefault("chunkIndex", "0");
        return new EmbeddingMatch<>(score, id, null, segment);
    }

    private Filter buildDocumentFilter(List<String> docUuids) {
        if (docUuids == null || docUuids.isEmpty()) return null;
        if (docUuids.size() == 1) return new IsEqualTo("document_id", docUuids.get(0));
        return new dev.langchain4j.store.embedding.filter.comparison.IsIn("document_id", docUuids);
    }

    /** 章节约束检索: 根据 sectionId 获取 chunk 范围，构造 Milvus 过滤表达式 */
    private Filter buildSectionChunkFilter(String sectionId) {
        if (sectionId == null || sectionId.isBlank()) return null;
        try {
            SectionCoverage cov = sectionCoverageService.getByDocAndSection(null, sectionId);
            if (cov == null) return null;
            int start = cov.getStartChunk() != null ? cov.getStartChunk() : 0;
            int end = cov.getEndChunk() != null ? cov.getEndChunk() : 0;
            if (start <= 0 || end <= 0 || start >= end) return null;
            log.info("章节约束检索: sectionId={}, chunkRange=[{}, {}]", sectionId, start, end);
            return new And(
                    new IsGreaterThanOrEqualTo("chunk_index", start),
                    new IsLessThanOrEqualTo("chunk_index", end));
        } catch (Exception e) {
            log.debug("获取章节 chunk 范围失败: sectionId={}, error={}", sectionId, e.getMessage());
            return null;
        }
    }

    private List<SourceReference> buildSources(List<EmbeddingMatch<TextSegment>> matches) {
        List<SourceReference> sources = new ArrayList<>();
        for (int i = 0; i < matches.size(); i++) {
            EmbeddingMatch<TextSegment> m = matches.get(i);
            TextSegment s = m.embedded();
            sources.add(new SourceReference(i + 1,
                    s.metadata().getString("document_id"),
                    s.metadata().getInteger("chunk_index"), s.text(), m.score(),
                    RetrievalMeta.isLexicalFallback(s) ? RetrievalMeta.MODE_LEXICAL_FALLBACK : "semantic"));
        }
        return sources;
    }

    // ===== 结果封装 =====

    public static class AiRagResult {
        private final boolean success;
        private final String answer;
        private final List<SourceReference> sources;
        private final String message;
        private AiRagResult(boolean s, String a, List<SourceReference> sr, String m) {
            this.success = s; this.answer = a; this.sources = sr; this.message = m;
        }
        public static AiRagResult success(String a, List<SourceReference> s) { return new AiRagResult(true, a, s, null); }
        public static AiRagResult empty(String m) { return new AiRagResult(false, null, Collections.emptyList(), m); }
        public boolean isSuccess() { return success; }
        public String getAnswer() { return answer; }
        public List<SourceReference> getSources() { return sources; }
        public String getMessage() { return message; }
    }

    public static class SourceReference {
        private final int index;
        private final String documentId;
        private final Integer chunkIndex;
        private final String content;
        private final double score;
        private final String retrievalMode;
        public SourceReference(int idx, String did, Integer ci, String c, double s) {
            this(idx, did, ci, c, s, "semantic");
        }
        public SourceReference(int idx, String did, Integer ci, String c, double s, String mode) {
            this.index = idx; this.documentId = did; this.chunkIndex = ci; this.content = c; this.score = s;
            this.retrievalMode = mode;
        }
        public int getIndex() { return index; }
        public String getDocumentId() { return documentId; }
        public Integer getChunkIndex() { return chunkIndex; }
        public String getContent() { return content; }
        public double getScore() { return score; }
        public String getRetrievalMode() { return retrievalMode; }
    }

    // ===== 成本计量 =====

    /**
     * 记录一次对话的 token 成本。
     *
     * <p>失败不影响主链路：埋点是"事后核算"数据，绝不能因为计量异常让用户拿不到回答。
     */
    private void meterChat(ChatResponse response, Long userId, String status) {
        var meter = this.usageMeter;
        if (meter == null || userId == null) {
            return;
        }
        try {
            String modelName = null;
            Integer inputTokens = null;
            Integer outputTokens = null;
            if (response != null && response.metadata() != null) {
                modelName = response.metadata().modelName();
                var usage = response.metadata().tokenUsage();
                if (usage != null) {
                    inputTokens = usage.inputTokenCount();
                    outputTokens = usage.outputTokenCount();
                }
            }
            meter.record(userId, com.edumerge.quota.QuotaKind.CHAT, modelName,
                    inputTokens, outputTokens, status);
        } catch (Exception e) {
            log.debug("对话成本埋点失败（不影响回答）: {}", e.getMessage());
        }
    }

    /** 无登录态（后台任务/匿名）时不计量，返回 null */
    private Long currentUserIdQuietly() {
        try {
            return com.edumerge.security.SecurityUtils.getCurrentUserId();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
