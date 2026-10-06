package com.edumerge.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class GenerateNoteRequest {

    @NotNull(message = "docId 不能为空")
    private Long docId;

    private String requirements;

    private String sectionContext;

    private Integer startChunk;

    private Integer endChunk;

    private String studyMode;

    private String examTrack;
}
