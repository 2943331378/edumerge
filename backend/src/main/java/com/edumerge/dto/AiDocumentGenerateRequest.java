package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class AiDocumentGenerateRequest {

    @NotBlank(message = "topic 不能为空")
    private String topic;

    @NotBlank(message = "title 不能为空")
    private String title;

    private String description;

    @NotEmpty(message = "sections 不能为空")
    private List<Section> sections;

    /** 大纲章节条目（用户在确认页可能编辑过的结构） */
    @Data
    public static class Section {
        private String title;
        private String summary;
    }
}
