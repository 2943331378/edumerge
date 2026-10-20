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
}
