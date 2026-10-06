package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class RenameDocumentRequest {

    @NotBlank(message = "标题不能为空")
    private String title;
}
