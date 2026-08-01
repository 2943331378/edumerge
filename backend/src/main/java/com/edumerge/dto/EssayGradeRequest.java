package com.edumerge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 主观题批改请求
 */
@Data
public class EssayGradeRequest {

    /** 文档 MySQL ID (可直接提供或由 sessionId 解析) */
    private Long docId;

    /** 文档 Milvus UUID (可直接提供或由 sessionId 解析) */
    private String docUuid;

    /** 会话 ID (非空时优先用于解析 docId + docUuid) */
    private String sessionId;

    /** 题目内容 */
    @NotBlank(message = "题目不能为空")
    @Size(min = 5, max = 500, message = "题目需 5-500 字")
    private String question;

    /** 学生作答 */
    @NotBlank(message = "作答不能为空")
    @Size(min = 20, max = 8000, message = "作答需 20-8000 字")
    private String answer;

    /** 大纲章节上下文 (可选) */
    private String sectionContext;

    /** chunk 范围起始 (可选) */
    private Integer startChunk;

    /** chunk 范围结束 (可选) */
    private Integer endChunk;
}
