package com.edumerge.dto;

import lombok.Data;

/**
 * 学科空间创建/更新请求。创建时 name 必填，更新时所有字段可空（空=不改）。
 */
@Data
public class SubjectRequest {

    private String name;
    private String description;
    private String color;
    private String targetExamDate; // yyyy-MM-dd
    private String status; // ACTIVE / ARCHIVED
}
