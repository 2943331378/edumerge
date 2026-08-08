package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 讲解文稿主表实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("lectures")
public class Lecture {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Long docId;
    private String title;

    /** DRAFTED|GENERATING|COMPLETE|PARTIAL|FAILED */
    private String status;

    private Integer targetMinutes;
    private String tone;
    private String examTrack;
    private String sectionContext;
    private Integer startChunk;
    private Integer endChunk;
    private Integer totalScenes;

    /** 用户确认后的讲解路线JSON */
    private String outlineJson;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
