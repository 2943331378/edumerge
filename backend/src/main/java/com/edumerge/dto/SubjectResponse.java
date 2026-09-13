package com.edumerge.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Builder
public class SubjectResponse {

    private Long id;
    private String name;
    private String description;
    private String color;
    private LocalDate targetExamDate;
    private String status;
    private Boolean isDefault;
    private Integer documentCount;
    private LocalDateTime createdAt;
}
