package com.edumerge.ai;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CitationSourcesTest {
    @Test
    void sseSourcesKeepExactOriginalLocation() {
        Metadata metadata = new Metadata().put("document_id", "2a61265544ed4ac6a89654080580ef76").put("chunk_index", 2);
        Map<String, Object> source = CitationSources.fromMatches(List.of(
                new EmbeddingMatch<>(0.87, "m1", null, TextSegment.from("条件概率", metadata)))).get(0);
        assertEquals(1, source.get("index"));
        assertEquals("2a61265544ed4ac6a89654080580ef76", source.get("documentId"));
        assertEquals(2, source.get("chunkIndex"));
        assertEquals("semantic", source.get("retrievalMode"));
    }

    @Test
    void fallbackNeverLosesItsUntrustworthyScoreMarker() {
        Metadata metadata = RetrievalMeta.markLexicalFallback(new Metadata().put("chunk_index", 0));
        Map<String, Object> source = CitationSources.fromMatches(List.of(
                new EmbeddingMatch<>(1.0, "m2", null, TextSegment.from("兜底", metadata)))).get(0);
        assertEquals(RetrievalMeta.MODE_LEXICAL_FALLBACK, source.get("retrievalMode"));
    }

    @Test
    void missingMetadataDoesNotInventChunkZero() {
        Map<String, Object> source = CitationSources.fromMatches(List.of(
                new EmbeddingMatch<>(0.1, "m3", null, TextSegment.from("历史片段")))).get(0);
        assertNull(source.get("chunkIndex"));
        assertNull(source.get("documentId"));
        assertTrue(CitationSources.fromMatches(null).isEmpty());
    }

    @Test
    void documentTitleAttachedWhenLookupProvidesIt() {
        List<Map<String, Object>> sources = CitationSources.fromMatches(
                List.of(match("t1", 0.9, "段落")),
                Map.of("2a61265544ed4ac6a89654080580ef76", "概率论讲义.pdf"));
        assertEquals("概率论讲义.pdf", sources.get(0).get("documentTitle"));
    }

    @Test
    void documentTitleIsNullWhenUuidMissingOrLookupFails() {
        // 标题查不到（文档已删/未收录）与无 UUID：字段为 null，前端回退「来源 N」
        List<Map<String, Object>> noTitle = CitationSources.fromMatches(
                List.of(match("t2", 0.9, "段落")), Map.of("otheruuid", "别的文档"));
        assertNull(noTitle.get(0).get("documentTitle"));
        // 旧签名（无标题表）保持兼容：字段存在但为 null
        List<Map<String, Object>> legacy = CitationSources.fromMatches(List.of(match("t3", 0.9, "段落")));
        assertNull(legacy.get(0).get("documentTitle"));
        assertTrue(legacy.get(0).containsKey("documentTitle"));
    }

    @Test
    void numberingFollowsMatchOrderContinuously() {
        List<EmbeddingMatch<TextSegment>> matches = List.of(
                match("a1", 0.9, "第一段"),
                match("a2", 0.85, "第二段"),
                match("a3", 0.8, "第三段"));
        List<Map<String, Object>> sources = CitationSources.fromMatches(matches);
        assertEquals(List.of(1, 2, 3), sources.stream().map(s -> s.get("index")).toList());
        // 内容顺序与编号顺序一致：编号 N 对应第 N 个检索结果，不重排
        assertEquals("第一段", sources.get(0).get("content"));
        assertEquals("第三段", sources.get(2).get("content"));
    }

    /**
     * 引用编号对齐的核心不变量：buildContext 注入给模型的【段落N】前缀与
     * SSE sources 帧的 index 来自同一个 matches 列表、同一顺序。
     * 模型按【段落N】标注的引用因此能稳定映射回来源对象。
     */
    @Test
    void contextParagraphNumberingAlignsWithSseSourceIndexes() {
        AiRagService service = newAiRagServiceWithNullDeps();
        List<EmbeddingMatch<TextSegment>> matches = List.of(
                match("b1", 0.9, "贝叶斯定理内容"),
                match("b2", 0.8, "条件概率内容"));
        String context = service.buildContext(matches);
        List<Map<String, Object>> sources = CitationSources.fromMatches(matches);
        for (Map<String, Object> source : sources) {
            int idx = (int) source.get("index");
            // 上下文里的【段落N】与 sources 帧的 index N 指向同一检索结果
            assertTrue(context.contains("【段落" + idx + "】"),
                    "context 缺少【段落" + idx + "】前缀");
            assertTrue(context.contains((String) source.get("content")));
        }
    }

    private static EmbeddingMatch<TextSegment> match(String id, double score, String text) {
        Metadata metadata = new Metadata()
                .put("document_id", "2a61265544ed4ac6a89654080580ef76")
                .put("chunk_index", 1);
        return new EmbeddingMatch<>(score, id, null, TextSegment.from(text, metadata));
    }

    /** buildContext/buildSources 为纯函数；用 null 依赖实例化即可，不触发任何外部设施 */
    private static AiRagService newAiRagServiceWithNullDeps() {
        return new AiRagService(null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }
}
