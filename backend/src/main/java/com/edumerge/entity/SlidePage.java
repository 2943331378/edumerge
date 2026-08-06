package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 演示文稿页表实体 — 对应 slide_pages 表
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("slide_pages")
public class SlidePage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long slideId;

    /** 页码(1-based) */
    private Integer pageIndex;

    private String pageTitle;

    /** 单页HTML(已 sanitize 后落库) */
    private String htmlContent;

    /** JSON: 页内动画标记列表 */
    private String animMarkers;

    /** COMPLETE|FAILED */
    private String status;

    private String errorMsg;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
