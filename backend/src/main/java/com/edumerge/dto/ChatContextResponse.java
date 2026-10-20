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

    // ═══════ A2 记忆透明: 来源溯源 DTO ═══════

    /** status: AVAILABLE 来源可查看 / SOURCE_DELETED 来源已删除或不可访问 / NO_SOURCE 无可追溯来源 */
    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class MemorySourceResponse {
        private Long memoryId;
        /** QUIZ_ATTEMPT / FLASHCARD / CHAT_HISTORY，无来源时为 null */
        private String sourceType;
        private String status;
        private String summary;
        private LocalDateTime sourceCreatedAt;
        /** 来源所属文档（用于跳转对应学习步骤），无则 null */
        private Long docId;
        /** 最多 5 条 */
        private List<SourceItem> items;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SourceItem {
        /** 题干 / 卡片问题 / 用户提问 */
        private String prompt;
        /** 用户作答 / 导师回复摘要 */
        private String answer;
        /** 参考答案 */
        private String reference;
        /** 解析 / 用户反馈原因 */
        private String note;
    }
}
