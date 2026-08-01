package com.edumerge.dto;

import lombok.Data;

/**
 * AI 生成主观题题目响应
 */
@Data
public class EssayQuestionResponse {

    /** 生成的题目 */
    private String question;

    /** 题目溯源片段 (截断 500 字) */
    private String sourceSegment;
}
