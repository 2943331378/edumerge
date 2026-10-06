package com.edumerge.dto;

import lombok.Data;

/** 导师对话偏好：defaultMode=教学模式(EXPLAIN/SOCRATIC/EXAM)，detailLevel=详细程度 */
@Data
public class UpdatePreferencesRequest {

    private String defaultMode;

    private String detailLevel;
}
