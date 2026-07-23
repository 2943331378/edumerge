package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChatContextResponse {

    private String docName;
    private int dueCardsCount;
    private List<WeaknessEntry> topWeaknesses;
    private List<String> currentSections;

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class WeaknessEntry {
        private String deckName;
        private double accuracyRate;
    }
}
