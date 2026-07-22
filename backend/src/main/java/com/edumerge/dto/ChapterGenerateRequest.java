package com.edumerge.dto;

import lombok.Data;

import java.util.List;

/**
 * 章节一键生成请求
 */
@Data
public class ChapterGenerateRequest {

    /** QUIZ, FLASHCARD, 或 both */
    private List<String> contentTypes;

    private Integer targetQuizCount;
    private Integer targetCardCount;
    private String studyMode;
    private String examTrack;
}
