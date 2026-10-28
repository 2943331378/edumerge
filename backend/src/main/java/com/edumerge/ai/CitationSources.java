package com.edumerge.ai;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** SSE 引用的唯一序列化入口，保留原文定位和检索降级标记。 */
public final class CitationSources {
    private CitationSources() { }

    public static List<Map<String, Object>> fromMatches(List<EmbeddingMatch<TextSegment>> matches) {
        return fromMatches(matches, java.util.Map.of());
    }

    /**
     * 带文档标题的序列化：titleByUuid 缺失对应 documentId 时 documentTitle 为 null，
     * 前端回退显示「来源 N」。编号机制与字段结构不变，仅追加可选字段（旧前端可忽略）。
     */
    public static List<Map<String, Object>> fromMatches(List<EmbeddingMatch<TextSegment>> matches,
                                                         Map<String, String> titleByUuid) {
        List<Map<String, Object>> sources = new ArrayList<>();
        if (matches == null) return sources;
        for (int i = 0; i < matches.size(); i++) {
            EmbeddingMatch<TextSegment> match = matches.get(i);
            if (match == null || match.embedded() == null) continue;
            TextSegment segment = match.embedded();
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("index", i + 1);
            source.put("content", segment.text());
            source.put("score", match.score());
            String documentId = segment.metadata().getString("document_id");
            source.put("documentId", documentId);
            source.put("documentTitle", documentId == null ? null : titleByUuid.get(documentId));
            // 缺少元数据时保留 null，不能误定位到第 0 段。
            source.put("chunkIndex", segment.metadata().getInteger("chunk_index"));
            source.put("retrievalMode", RetrievalMeta.isLexicalFallback(segment)
                    ? RetrievalMeta.MODE_LEXICAL_FALLBACK : "semantic");
            sources.add(source);
        }
        return sources;
    }
}
