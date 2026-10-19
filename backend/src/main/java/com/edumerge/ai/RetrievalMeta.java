package com.edumerge.ai;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;

import java.util.Collection;

/**
 * 检索结果来源标注 —— 区分「语义检索」与「降级兜底」。
 *
 * <p>背景：Milvus / Embedding API 不可用时，生成器会从 MySQL 直接取文档的前 N 块
 * 作为上下文（词法兜底）。这个降级是必要的（否则功能全挂），但它是**按 chunk_index
 * 顺序**取的，不是按语义相关性取的；而它返回的 {@code score} 只是为了让排序稳定而
 * 构造的占位值（1.0、0.99…），不代表任何真实相关度。
 *
 * <p>问题在于：降级结果此前和语义检索结果在数据结构上完全无法区分，
 * 一旦有代码把 score 用于「显示相关度」或「按相关度过滤」，就会把占位值当真值，
 * 产出「看起来很有把握、实际是随便取了前几块」的答案。
 *
 * <p>因此任何兜底路径都必须打上 {@link #MODE_KEY} 标记，消费方据此决定
 * 是否信任 score。约定：<b>带此标记的分数一律不得作为相关度展示或阈值判断依据。</b>
 */
public final class RetrievalMeta {

    /** 元数据键：检索结果来源模式 */
    public static final String MODE_KEY = "retrieval_mode";

    /** 词法兜底：按 chunk 顺序取块，score 仅为排序占位值 */
    public static final String MODE_LEXICAL_FALLBACK = "lexical_fallback";

    private RetrievalMeta() {
    }

    /** 给 segment 元数据打上词法兜底标记 */
    public static Metadata markLexicalFallback(Metadata metadata) {
        return metadata.put(MODE_KEY, MODE_LEXICAL_FALLBACK);
    }

    /** 该片段是否来自词法兜底（其 score 不可信） */
    public static boolean isLexicalFallback(TextSegment segment) {
        return segment != null
                && segment.metadata() != null
                && MODE_LEXICAL_FALLBACK.equals(segment.metadata().getString(MODE_KEY));
    }

    /** 结果集中是否至少有一条来自词法兜底 */
    public static boolean anyLexicalFallback(Collection<EmbeddingMatch<TextSegment>> matches) {
        if (matches == null || matches.isEmpty()) {
            return false;
        }
        for (EmbeddingMatch<TextSegment> m : matches) {
            if (m != null && isLexicalFallback(m.embedded())) {
                return true;
            }
        }
        return false;
    }
}
