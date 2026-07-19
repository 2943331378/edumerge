package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RecapResponse {

    private RecapStats stats;
    private String recapText;
    private String actionSuggestion;
    private String recapDate;

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class RecapStats {
        private int totalQuizzes;
        private int correctQuizzes;
        private int totalFlashcards;
        private Map<Integer, Integer> qualityDistribution;
        private List<WeakConcept> weakConcepts;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class WeakConcept {
        private Long conceptId;
        private String conceptName;
        private int wrongCount;
        private String errorPattern;
    }
}
