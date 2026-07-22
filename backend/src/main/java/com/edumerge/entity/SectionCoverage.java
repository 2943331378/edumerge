package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 章节覆盖进度 — 追踪应试模式下每章的生成与掌握状态
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("section_coverage")
public class SectionCoverage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;
    private Long userId;
    private String sectionId;
    private String sectionTitle;
    private Integer level;
    private String weight;
    private Integer startChunk;
    private Integer endChunk;
    private String keyConceptsJson;
    private Integer quizTarget;
    private Integer cardTarget;
    private Integer quizCount;
    private Integer cardCount;
    private String coveredConceptsJson;

    /** PENDING|GENERATING|PARTIAL|READY|FAILED */
    private String status;

    /** 掌握度 0-100 */
    private Integer mastery;

    private LocalDateTime lastGeneratedAt;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
