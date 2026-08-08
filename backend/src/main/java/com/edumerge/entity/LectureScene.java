package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 讲解文稿场景表实体。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("lecture_scenes")
public class LectureScene {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long lectureId;
    private Integer sceneNo;
    private String title;
    private String role;
    private String template;
    private Integer durationSec;

    /** 视觉内容JSON */
    private String visualJson;

    /** 分段讲解JSON */
    private String narrationJson;

    /** 原文引用JSON */
    private String sourceRefsJson;

    /** COMPLETE|FAILED */
    private String status;

    private String errorMsg;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
