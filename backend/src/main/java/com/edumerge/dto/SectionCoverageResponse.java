package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 章节覆盖响应 — 大纲页进度展示
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SectionCoverageResponse {

    private List<SectionItem> sections;
    private Summary summary;

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class SectionItem {

        private String sectionId;
        private String title;
        private Integer level;
        private String weight;
        private Integer startChunk;
        private Integer endChunk;
        private List<String> keyConcepts;
        private Integer quizCount;
        private Integer quizTarget;
        private Integer cardCount;
        private Integer cardTarget;
        private String status;
        private Integer mastery;
        private Double accuracy;
    }

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Summary {

        private int totalSections;
        private int readySections;
        private double overallCoverage;
    }
}
