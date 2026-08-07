package com.edumerge.ai;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * AiSlideGenerator 单元测试 — mock ChatModel, 覆盖大纲/单页生成/重试降级/危险输出拦截
 */
@ExtendWith(MockitoExtension.class)
class AiSlideGeneratorTest {

    @Mock(name = "contentModel")
    private ChatModel contentModel;

    @Mock(name = "outlineModel")
    private ChatModel outlineModel;

    @Mock
    private EmbeddingModel embeddingModel;

    @Mock
    private com.edumerge.store.MilvusEmbeddingStore embeddingStore;

    @InjectMocks
    private AiSlideGenerator generator;

    private static final String GOOD_PAGE = """
            ```html
            <h2>供需曲线</h2>
            <section data-anim="fade-in">
            <p class="anim">需求增加导致曲线上移</p>
            <svg viewBox="0 0 100 100"><rect x="10" y="10" width="20" height="20"/></svg>
            </section>
            ```
            """;

    @BeforeEach
    void setUp() throws Exception {
        var omField = AiGeneratorBase.class.getDeclaredField("objectMapper");
        omField.setAccessible(true);
        omField.set(generator, new com.fasterxml.jackson.databind.ObjectMapper());

        TextSegment seg = TextSegment.from("教材内容：需求曲线向右移动会导致均衡价格上升，均衡数量增加。",
                dev.langchain4j.data.document.Metadata.from("document_id", "test-uuid").put("chunk_index", "0"));
        EmbeddingMatch<TextSegment> match = new EmbeddingMatch<>(0.9, "id-0", null, seg);
        lenient().when(embeddingStore.search(any(EmbeddingSearchRequest.class)))
                .thenReturn(new EmbeddingSearchResult<>(List.of(match)));
        lenient().when(embeddingModel.embed(anyString()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    dev.langchain4j.model.output.Response<dev.langchain4j.data.embedding.Embedding> resp =
                            mock(dev.langchain4j.model.output.Response.class);
                    when(resp.content()).thenReturn(dev.langchain4j.data.embedding.Embedding.from(new float[1024]));
                    return resp;
                });
    }

    // ═══════ 大纲生成 ═══════

    @Test
    void generateOutline_parsesTitles() {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from(
                "[{\"title\":\"概念引入\"},{\"title\":\"核心定义\"},{\"title\":\"机制原理\"},{\"title\":\"关键流程\"},{\"title\":\"典型示例\"},{\"title\":\"易错辨析\"},{\"title\":\"应用场景\"},{\"title\":\"总结回顾\"}]"));
        when(outlineModel.chat(anyList())).thenReturn(resp);

        List<AiSlideGenerator.OutlineItem> items = generator.generateOutline(
                1L, "test-uuid", null, null, null, "UNDERSTAND", null);

        assertEquals(8, items.size());
        assertEquals("概念引入", items.get(0).title());
        assertEquals(1, items.get(0).no());
    }

    @Test
    void generateOutline_llmFailure_fallsBackToDefault() {
        when(outlineModel.chat(anyList())).thenThrow(new RuntimeException("model down"));

        List<AiSlideGenerator.OutlineItem> items = generator.generateOutline(
                1L, "test-uuid", null, null, null, null, null);

        assertEquals(HtmlSlideParser.FALLBACK_OUTLINE.length, items.size());
        assertEquals("概念引入", items.get(0).title());
    }

    @Test
    void generateOutline_garbageJson_fallsBackToDefault() {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from("这不是JSON，纯文本回复"));
        when(outlineModel.chat(anyList())).thenReturn(resp);

        List<AiSlideGenerator.OutlineItem> items = generator.generateOutline(
                1L, "test-uuid", null, null, null, null, null);

        assertEquals(HtmlSlideParser.FALLBACK_OUTLINE.length, items.size());
    }

    // ═══════ 单页生成 ═══════

    @Test
    void generatePage_success_returnsSanitizedHtml() {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from(GOOD_PAGE));
        when(contentModel.chat(anyList())).thenReturn(resp);

        AiSlideGenerator.PageResult result = generator.generatePage(
                1L, "test-uuid", null, null, null, "UNDERSTAND", null,
                1, 8, "供需曲线");

        assertTrue(result.ok(), "error=" + result.error());
        assertNotNull(result.html());
        assertTrue(result.html().contains("<h2>供需曲线</h2>"));
        assertNotNull(result.animMarkers());
        assertTrue(result.animMarkers().contains("\"revealCount\":1"));
    }

    @Test
    void generatePage_dangerousOutput_failsWithoutRetry() {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from(
                "```html\n<h2>恶意</h2><script>alert(1)</script>\n```"));
        when(contentModel.chat(anyList())).thenReturn(resp);

        AiSlideGenerator.PageResult result = generator.generatePage(
                1L, "test-uuid", null, null, null, null, null,
                1, 8, "恶意页");

        assertFalse(result.ok());
        // 危险输出不触发降级重试
        verify(outlineModel, never()).chat(anyList());
    }

    @Test
    void generatePage_parseFailure_retriesWithFallbackModel() {
        // 主模型输出无危险但缺 h2(校验失败)
        ChatResponse badResp = mock(ChatResponse.class);
        when(badResp.aiMessage()).thenReturn(AiMessage.from(
                "```html\n<p>缺少标题的内容</p>\n```"));
        when(contentModel.chat(anyList())).thenReturn(badResp);

        // 降级模型输出合格
        ChatResponse goodResp = mock(ChatResponse.class);
        when(goodResp.aiMessage()).thenReturn(AiMessage.from(GOOD_PAGE));
        when(outlineModel.chat(anyList())).thenReturn(goodResp);

        AiSlideGenerator.PageResult result = generator.generatePage(
                1L, "test-uuid", null, null, null, null, null,
                1, 8, "重试页");

        assertTrue(result.ok(), "error=" + result.error());
        verify(contentModel).chat(anyList());
        verify(outlineModel).chat(anyList());
    }

    @Test
    void generatePage_bothFail_returnsError() {
        ChatResponse badResp = mock(ChatResponse.class);
        when(badResp.aiMessage()).thenReturn(AiMessage.from(
                "```html\n<p>没有标题</p>\n```"));
        when(contentModel.chat(anyList())).thenReturn(badResp);
        when(outlineModel.chat(anyList())).thenReturn(badResp);

        AiSlideGenerator.PageResult result = generator.generatePage(
                1L, "test-uuid", null, null, null, null, null,
                1, 8, "双失败页");

        assertFalse(result.ok());
        assertNull(result.html());
    }

    // ═══════════ 批量流式生成 ═══════════

    @Test
    void generatePagesStreaming_sinkReceivesOrderedResults() {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from(GOOD_PAGE));
        when(contentModel.chat(anyList())).thenReturn(resp);

        List<AiSlideGenerator.OutlineItem> outline = List.of(
                new AiSlideGenerator.OutlineItem(1, "页一"),
                new AiSlideGenerator.OutlineItem(2, "页二"),
                new AiSlideGenerator.OutlineItem(3, "页三"));

        List<AiSlideGenerator.PageResult> results = new ArrayList<>();
        generator.generatePagesStreaming("共享上下文", 1L, "test-uuid", null, null, outline,
                results::add);

        assertEquals(3, results.size());
        // 顺序保持: 1,2,3 (并行完成顺序不保证, 但回调必须有序)
        assertEquals(1, results.get(0).pageIndex());
        assertEquals(2, results.get(1).pageIndex());
        assertEquals(3, results.get(2).pageIndex());
        assertTrue(results.stream().allMatch(AiSlideGenerator.PageResult::ok));
        // 上下文共享: 批量调用不复用上下文构建(单测环境无 Milvus, 由 SlideService 层保证)
    }

    @Test
    void generatePagesStreaming_sinkThrows_interruptsRemainingBatches() {
        ChatResponse resp = mock(ChatResponse.class);
        when(resp.aiMessage()).thenReturn(AiMessage.from(GOOD_PAGE));
        when(contentModel.chat(anyList())).thenReturn(resp);

        List<AiSlideGenerator.OutlineItem> outline = List.of(
                new AiSlideGenerator.OutlineItem(1, "页一"),
                new AiSlideGenerator.OutlineItem(2, "页二"),
                new AiSlideGenerator.OutlineItem(3, "页三"),
                new AiSlideGenerator.OutlineItem(4, "页四"),
                new AiSlideGenerator.OutlineItem(5, "页五"));

        // 收到第 2 页后抛异常(模拟客户端断开): 第 5 页所在批次不再启动。
        // 注意: 每批 4 页并行, 回调发生在整批完成后 → 批 1(1-4)全部生成完(4 次调用),
        // 批 2(5)不启动; 中断粒度 = 单批完成时间(并发提升的代价)
        assertThrows(RuntimeException.class, () -> generator.generatePagesStreaming(
                "共享上下文", 1L, "test-uuid", null, null, outline,
                r -> {
                    if (r.pageIndex() == 2) throw new RuntimeException("client disconnected");
                }));
        // 5 页 = 2 批(4+1): 批 1 完成(4 次调用), 批 2 不启动 → contentModel.chat 调用 4 次
        verify(contentModel, times(4)).chat(anyList());
    }
}
