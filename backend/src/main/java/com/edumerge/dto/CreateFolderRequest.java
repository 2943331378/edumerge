package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CreateFolderRequest {

    @NotBlank(message = "文件夹名称不能为空")
    private String name;

    private String color;

    private Long parentId;

    private Integer sortOrder;
}
