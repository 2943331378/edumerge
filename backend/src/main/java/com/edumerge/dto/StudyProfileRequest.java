package com.edumerge.dto;

import lombok.Data;

/**
 * 学习档案更新请求 — mode / track / examDate
 */
@Data
public class StudyProfileRequest {

    private String studyMode;
    private String examTrack;
    private String examDate; // ISO date string
}
