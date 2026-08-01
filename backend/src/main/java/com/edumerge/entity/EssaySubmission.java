package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 主观题批改记录实体
 *
 * 数据素质说明:
 * - doc_id + source_segment 实现批改记录与源文档的精确关联，满足"可追溯性"要求
 * - feedback_json 采用 JSON 格式存储结构化批改结果，灵活适配前端渲染
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("essay_submissions")
public class EssaySubmission {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 创建用户 ID */
    private Long userId;

    /** 关联源文档 ID */
    private Long docId;

    /** 题目内容 */
    private String question;

    /** 学生作答 */
    private String answer;

    /** 批改评分 0-100 */
    private Integer score;

    /** 批改结果 JSON (EssayFeedback 结构) */
    private String feedbackJson;

    /** 题目溯源片段 */
    private String sourceSegment;

    /** 大纲节点 id */
    private String sectionId;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
