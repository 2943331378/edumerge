package com.edumerge.ai;

import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentChunk;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;

/**
 * 检索降级标注测试 —— 降级结果必须可被识别，否则下游会把占位 score 当成真实相关度。
 */
class AiGeneratorBaseRetrievalFallbackTest {

    /** 暴露 protected 检索入口的最小测试子类 */
    static class TestGenerator extends AiGeneratorBase {
        List<EmbeddingMatch<TextSegment>> retrieve(String docUuid, int topK) {
            return retrieveTopChunks(docUuid, topK, "核心概念");
        }
    }

    private TestGenerator generator;
    private com.edumerge.store.MilvusEmbeddingStore store;
    private com.edumerge.mapper.DocumentMapper documentMapper;
    private com.edumerge.mapper.DocumentChunkMapper chunkMapper;

    @BeforeEach
    void setUp() {
        generator = new TestGenerator();
        store = mock(com.edumerge.store.MilvusEmbeddingStore.class);
        documentMapper = mock(com.edumerge.mapper.DocumentMapper.class);
        chunkMapper = mock(com.edumerge.mapper.DocumentChunkMapper.class);

        EmbeddingModel embeddingModel = Mockito.mock(EmbeddingModel.class);
        Mockito.when(embeddingModel.embed(anyString()))
                .thenThrow(new RuntimeException("embedding API 503"));
        Mockito.when(store.search(any(EmbeddingSearchRequest.class)))
                .thenThrow(new RuntimeException("Milvus 不可用"));

        ReflectionTestUtils.setField(generator, "embeddingModel", embeddingModel);
        ReflectionTestUtils.setField(generator, "embeddingStore", store);
        ReflectionTestUtils.setField(generator, "documentMapper", documentMapper);
        ReflectionTestUtils.setField(generator, "documentChunkMapper", chunkMapper);
        ReflectionTestUtils.setField(generator, "similarityThreshold", 0.35d);
    }

    private DocumentChunk chunk(int index, String content) {
        return DocumentChunk.builder()
                .id((long) index)
                .documentId(1L)
                .chunkIndex(index)
                .content(content)
                .build();
    }

    @Test
    void retrieveTopChunks_marksLexicalFallbackWhenVectorSearchFails() {
        Document doc = Document.builder().id(1L).documentId("uuid-1").build();
        Mockito.when(documentMapper.selectOne(any())).thenReturn(doc);
        Mockito.when(chunkMapper.selectList(any()))
                .thenReturn(List.of(chunk(0, "第一块"), chunk(1, "第二块")));

        List<EmbeddingMatch<TextSegment>> matches = generator.retrieve("uuid-1", 5);

        assertEquals(2, matches.size());
        // 关键断言：降级结果必须带标记，消费方据此知道 score 不可信
        assertTrue(RetrievalMeta.anyLexicalFallback(matches));
        assertTrue(matches.stream().allMatch(m -> RetrievalMeta.isLexicalFallback(m.embedded())));
        assertEquals("第一块", matches.get(0).embedded().text());
        assertEquals("uuid-1", matches.get(0).embedded().metadata().getString("document_id"));
    }

    @Test
    void retrieveTopChunks_returnsEmptyWithoutFallbackMarkWhenDocumentMissing() {
        Mockito.when(documentMapper.selectOne(any())).thenReturn(null);

        List<EmbeddingMatch<TextSegment>> matches = generator.retrieve("uuid-x", 5);

        assertTrue(matches.isEmpty());
        assertFalse(RetrievalMeta.anyLexicalFallback(matches));
    }

    @Test
    void lexicalFallbackDetection_doesNotFlagNormalSegments() {
        TextSegment semantic = TextSegment.from("正常片段");
        TextSegment degraded = TextSegment.from("降级片段",
                RetrievalMeta.markLexicalFallback(new dev.langchain4j.data.document.Metadata()));

        assertFalse(RetrievalMeta.isLexicalFallback(semantic));
        assertTrue(RetrievalMeta.isLexicalFallback(degraded));
        assertFalse(RetrievalMeta.anyLexicalFallback(List.of()));
    }
}
