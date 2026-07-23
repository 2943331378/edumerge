package com.edumerge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatContextResponse {

    private String docName;
    private int dueCardsCount;
    private List<WeaknessEntry> topWeaknesses;
    private List<String> currentSections;

    /** Phase 3: 基于 due + weak + memory 的主动建议 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String proactiveSuggestion;

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class WeaknessEntry {
        private String deckName;
        private double accuracyRate;
    }

    // ═══════ Phase 3: 记忆相关 DTO ═══════

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class MemoryListResponse {
        private List<MemoryEntry> memories;
        private Map<String, String> preferences;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class MemoryEntry {
        private Long id;
        private String kind;
        private String content;
        private String evidence;
        private Long docId;
        private LocalDateTime createdAt;
    }
}
