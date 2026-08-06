package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 演示文稿主表实体 — 对应 slides 表
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("slides")
public class Slide {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;
    private Long userId;
    private Long sectionId;
    private String title;

    /** 关联卡片组ID(走统一资产列表时使用) */
    private Long deckId;

    /** GENERATING|COMPLETE|PARTIAL|FAILED */
    private String status;

    private Integer totalPages;
    private String studyMode;
    private String examTrack;

    /** 生成参数(支持重新生成/重试, 无需前端回传) */
    private String sectionContext;
    private Integer startChunk;
    private Integer endChunk;

    /** 消耗配额次数(页数) */
    private Integer quotaCost;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
