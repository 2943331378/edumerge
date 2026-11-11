package com.edumerge.config;

import com.edumerge.ai.JpaChatMemoryStore;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.store.MilvusEmbeddingStore;
import dev.langchain4j.http.client.jdk.JdkHttpClient;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import io.milvus.client.MilvusServiceClient;
import io.milvus.param.MetricType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Function;

/**
 * 向量存储及大模型配置类
 * 配置 EmbeddingModel、MilvusEmbeddingStore 和 ChatModel
 *
 * <p>注意：名称以 {@code platform*} 开头的 Bean 是<b>平台默认模型</b>，
 * 作为模型路由的兜底实例使用。业务代码注入的 {@code contentChatModel} 等名称
 * 由 {@link ModelRouterConfig} 注册的路由型代理提供，支持按用户切换模型；
 * 未开启用户自选时，代理会直接透传到这里的平台默认实例，行为与改造前一致。
 */
@Slf4j
@Configuration
public class MilvusVectorStoreConfig {

    // ===== OpenAI 兼容 API 配置 =====
    // 优先从环境变量读取，回退到 application.yml 配置
    @Value("#{systemEnvironment['DEEPSEEK_API_KEY'] ?: '${langchain4j.openai.api-key:}'}")
    private String apiKey;

    @Value("${langchain4j.openai.base-url:https://api.deepseek.com/v1}")
    private String baseUrl;

    @Value("${langchain4j.openai.model:deepseek-flash}")
    private String chatModelName;

    // Embedding 可单独配置 (因 DeepSeek 不支持 embeddings API)
    @Value("#{systemEnvironment['DASHSCOPE_API_KEY'] ?: '${langchain4j.openai.embedding-api-key:}'}")
    private String embeddingApiKey;

    // 内容生成模型可单独配置 API Key (默认使用 DeepSeek)
    @Value("#{systemEnvironment['DEEPSEEK_API_KEY'] ?: '${langchain4j.openai.api-key:}'}")
    private String contentApiKey;

    @Value("${langchain4j.openai.embedding-base-url:#{null}}")
    private String embeddingBaseUrl;

    @Value("${langchain4j.openai.embedding-model:text-embedding-3-small}")
    private String embeddingModelName;

    // ===== Milvus 向量库配置 =====
    @Value("${app.rag.collection-name:edumerge_knowledge_chunks}")
    private String collectionName;

    @Value("${app.rag.embedding-dimension:1024}")
    private int embeddingDimension;

    @Value("${app.rag.top-k:5}")
    private int topK;

    @Value("${app.rag.similarity-threshold:0.35}")
    private double similarityThreshold;

    /**
     * 向量化模型 (OpenAI 兼容 API)
     * 支持独立配置 baseUrl 和 apiKey，未配置时回退到 chat 模型配置
     */
    @Bean
    public EmbeddingModel embeddingModel() {
        String embBaseUrl = embeddingBaseUrl != null ? embeddingBaseUrl : baseUrl;
        String embApiKey = embeddingApiKey != null ? embeddingApiKey : apiKey;
        log.info("初始化 OpenAI Embedding 模型: {} (baseUrl={})", embeddingModelName, embBaseUrl);
        return OpenAiEmbeddingModel.builder()
                .baseUrl(embBaseUrl)
                .apiKey(embApiKey)
                .modelName(embeddingModelName)
                .timeout(Duration.ofSeconds(60))
                .build();
    }

    /**
     * 大语言聊天模型 (OpenAI 兼容 API)
     */
    @Bean
    @org.springframework.context.annotation.Primary
    public ChatModel chatLanguageModel() {
        log.info("初始化 OpenAI Chat 模型: {} (baseUrl={})", chatModelName, baseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(chatModelName)
                .temperature(0.1)
                .timeout(Duration.ofSeconds(300))
                .build();
    }

    /**
     * Agent 路径专用 Chat 模型 (deepseek-v4-pro, 更强 tool calling 能力)
     */
    @Bean("platformAgentChatModel")
    public ChatModel agentChatModel(
            @Value("${app.ai.agent.model:deepseek-v4-pro}") String agentModel) {
        log.info("初始化 Agent 专用 Chat 模型: {} (baseUrl={})", agentModel, baseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(agentModel)
                .temperature(0.1)
                .timeout(Duration.ofSeconds(300))
                .build();
    }

    /**
     * Agent 路径专用 Streaming 模型 (deepseek-v4-pro, 用于 final answer 流式输出)
     */
    @Bean("platformAgentStreamingChatModel")
    public StreamingChatModel agentStreamingChatModel(
            @Value("${app.ai.agent.model:deepseek-v4-pro}") String agentModel) {
        log.info("初始化 Agent 专用 Streaming 模型: {} (baseUrl={})", agentModel, baseUrl);
        return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(agentModel)
                .temperature(0.1)
                .timeout(Duration.ofSeconds(300))
                .build();
    }

    /**
     * 大纲生成专用快速模型 (deepseek-flash, 用于大纲/学科分类等轻量任务)
     * thinking 开启(质量优先) + budget_tokens 256 提示推理量: 否则推理无上限,
     * 与 maxTokens 叠加时思维链耗尽预算 → content 为空(2026-08-07 线上事故根因)。
     * 实测 budget_tokens 仅为提示(实际推理可达 20000+ 字符), maxTokens 兜底才是关键。
     */
    @Bean("outlineChatModel")
    public ChatModel outlineChatModel() {
        log.info("初始化大纲生成专用模型: deepseek-flash (baseUrl={}, thinking=budget256, maxTokens=16384)", baseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName("deepseek-flash")
                .temperature(0.2)
                .maxTokens(16384)
                .timeout(Duration.ofSeconds(180))
                .customParameters(Map.of("thinking", Map.of("type", "enabled", "budget_tokens", 256)))
                .build();
    }

    /**
     * 演示文稿页生成专用快速模型 (deepseek-flash, temp 0.3, maxTokens 32768)
     * thinking 开启 + budget_tokens 256: 推理保证结构/内容质量。
     * 注意 max_tokens 是推理+输出总预算(实测模型真实推理可达 23000+ 字符, budget_tokens
     * 只是提示非硬限) — 16384 在复杂页(如 TCP 报文段格式)仍被吃空致 content 为空(线上失败根因),
     * 32768 实测复杂页完整输出 12895 字符(finish=stop)。
     * 配套前端"生成中流式查看": 第一页生成完即可预览, 后续页持续点亮。
     */
    @Bean("slideChatModel")
    public ChatModel slideChatModel() {
        log.info("初始化演示文稿页生成模型: deepseek-flash (baseUrl={}, maxTokens=32768, thinking=budget256)", baseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName("deepseek-flash")
                .temperature(0.3)
                .maxTokens(32768)
                .timeout(Duration.ofSeconds(240))
                .customParameters(Map.of("thinking", Map.of("type", "enabled", "budget_tokens", 256)))
                .build();
    }

    /**
     * 内容生成模型 (DeepSeek, 用于笔记/测验/思维导图)
     */
    @Bean("platformContentChatModel")
    public ChatModel contentChatModel(
            @Value("${app.ai.content.base-url:https://api.deepseek.com/v1}") String contentBaseUrl,
            @Value("${app.ai.content.model:deepseek-flash}") String contentModel) {
        log.info("初始化内容生成模型: {} (baseUrl={}, maxTokens=8192)", contentModel, contentBaseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(contentBaseUrl)
                .apiKey(contentApiKey)
                .modelName(contentModel)
                .temperature(0.3)
                .maxTokens(8192)
                .topP(0.85)
                .timeout(Duration.ofSeconds(180))
                .build();
    }

    /**
     * 闪卡生成专用模型 (较高 temperature 激发情境构建创造性)
     */
    @Bean("platformFlashcardChatModel")
    public ChatModel flashcardChatModel(
            @Value("${app.ai.content.base-url:https://api.deepseek.com/v1}") String contentBaseUrl,
            @Value("${app.ai.content.model:deepseek-flash}") String contentModel) {
        log.info("初始化闪卡生成模型: {} (baseUrl={}, temperature=0.6)", contentModel, contentBaseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(contentBaseUrl)
                .apiKey(contentApiKey)
                .modelName(contentModel)
                .temperature(0.6)
                .maxTokens(4096)
                .topP(0.85)
                .timeout(Duration.ofSeconds(180))
                .build();
    }

    /**
     * 内容生成流式模型 (DeepSeek, 用于笔记/思维导图 SSE 流式输出)
     */
    @Bean("platformStreamingContentChatModel")
    public StreamingChatModel streamingContentChatModel(
            @Value("${app.ai.content.base-url:https://api.deepseek.com/v1}") String contentBaseUrl,
            @Value("${app.ai.content.model:deepseek-flash}") String contentModel) {
        log.info("初始化内容生成流式模型: {} (baseUrl={}, maxTokens=8192)", contentModel, contentBaseUrl);
        return OpenAiStreamingChatModel.builder()
                .baseUrl(contentBaseUrl)
                .apiKey(contentApiKey)
                .modelName(contentModel)
                .temperature(0.3)
                .maxTokens(8192)
                .topP(0.85)
                .timeout(Duration.ofSeconds(180))
                .build();
    }

    /**
     * EXAM 模式内容生成模型 (低温度 0.15, 用于应试题目/卡片)
     */
    @Bean("platformExamChatModel")
    public ChatModel examChatModel(
            @Value("${app.ai.content.base-url:https://api.deepseek.com/v1}") String contentBaseUrl,
            @Value("${app.ai.content.model:deepseek-flash}") String contentModel) {
        log.info("初始化 EXAM 模式生成模型: {} (baseUrl={}, temperature=0.15)", contentModel, contentBaseUrl);
        return OpenAiChatModel.builder()
                .baseUrl(contentBaseUrl)
                .apiKey(contentApiKey)
                .modelName(contentModel)
                .temperature(0.15)
                .maxTokens(8192)
                .topP(0.85)
                .timeout(Duration.ofSeconds(300))
                .build();
    }

    /**
     * Vision 模型 (用于图片/扫描版 PDF OCR, 复用 DashScope API Key)
     */
    @Bean("visionChatModel")
    public ChatModel visionChatModel(
            @Value("${app.ai.vision.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}") String visionBaseUrl,
            @Value("#{systemEnvironment['DASHSCOPE_API_KEY'] ?: '${langchain4j.openai.embedding-api-key:}'}") String visionApiKey,
            @Value("${app.ai.vision.model:qwen3-vl-plus}") String visionModel,
            @Value("${app.ai.vision.max-tokens:4096}") int visionMaxTokens,
            @Value("${app.ai.vision.read-timeout-seconds:120}") int visionReadTimeoutSeconds) {
        log.info("初始化 Vision 模型: {} (baseUrl={}, maxTokens={}, readTimeout={}s)",
                visionModel, visionBaseUrl, visionMaxTokens, visionReadTimeoutSeconds);
        Duration readTimeout = Duration.ofSeconds(visionReadTimeoutSeconds);
        return OpenAiChatModel.builder()
                .baseUrl(visionBaseUrl)
                .apiKey(visionApiKey)
                .modelName(visionModel)
                // 逐页 OCR 是长输出：不显式设置会退回供应商默认上限，密排页面可能被截断
                .maxTokens(visionMaxTokens)
                .temperature(0.1)
                .timeout(readTimeout)
                // 只设 timeout 不够：JdkHttpClient 不会据此中断 socket 读，
                // 挂住的 OCR 调用会永久占住并发许可，整条文档处理卡死、消息长时间不 ack
                // （2026-11-11 实测卡死 >10 分钟，只能重启）。这里显式给 HTTP 客户端设读超时。
                .httpClientBuilder(JdkHttpClient.builder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .readTimeout(readTimeout))
                // 超时本身已耗掉一个读超时窗口，重试只保留 1 次（默认 3 次会把单页拖到数分钟）
                .maxRetries(1)
                .build();
    }

    /**
     * 流式聊天模型 (用于 SSE 逐字推送)
     */
    @Bean
    public StreamingChatModel streamingChatLanguageModel() {
        log.info("初始化 OpenAI Streaming Chat 模型: {} (baseUrl={})", chatModelName, baseUrl);
        return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(chatModelName)
                .temperature(0.1)
                .timeout(Duration.ofSeconds(300))
                .build();
    }

    /**
     * Milvus 向量存储 (桥接 LangChain4j 与 Milvus)
     */
    @Bean
    @Lazy
    public MilvusEmbeddingStore milvusEmbeddingStore(MilvusServiceClient milvusClient) {
        log.info("初始化 Milvus 向量存储: 集合={}, 维度={}", collectionName, embeddingDimension);
        return new MilvusEmbeddingStore(
                milvusClient,
                collectionName,
                embeddingDimension,
                MetricType.COSINE
        );
    }

    /**
     * ChatMemoryStore — MySQL 持久化对话历史
     */
    @Bean
    public ChatMemoryStore chatMemoryStore(ChatHistoryMapper chatHistoryMapper,
                                            @Value("${app.chat.memory-window:10}") int memoryWindow) {
        return new JpaChatMemoryStore(chatHistoryMapper, memoryWindow);
    }

    /**
     * ChatMemoryProvider — 每个会话保留最近 N 轮对话, 持久化到 MySQL
     * maxMessages = memoryWindow * 2 (每轮 = User + AI 两条消息)
     */
    @Bean
    public Function<String, ChatMemory> chatMemoryProvider(ChatMemoryStore chatMemoryStore,
                                                            @Value("${app.chat.memory-window:10}") int memoryWindow) {
        return (String memoryId) -> MessageWindowChatMemory.builder()
                .id(memoryId)
                .maxMessages(memoryWindow * 2)
                .chatMemoryStore(chatMemoryStore)
                .build();
    }
}
