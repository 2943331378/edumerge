package com.edumerge.dto;

import lombok.Data;

/** 部分更新：字段为 null 表示不修改 */
@Data
public class UpdateFolderRequest {

    private String name;

    private String color;

    private Integer sortOrder;
}
