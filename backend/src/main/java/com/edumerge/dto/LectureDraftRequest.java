package com.edumerge.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class LectureDraftRequest {

    @NotNull(message = "docId 不能为空")
    private Long docId;

    private String title;

    private List<String> sectionIds;

    private String rangeLabel;

    private String sectionContext;

    private Integer startChunk;

    private Integer endChunk;

    private Integer targetMinutes;

    private String tone;

    private String examTrack;
}
