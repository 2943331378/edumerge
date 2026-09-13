package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 学科空间 — 多文档学习的组织单元。
 * 一个学科可挂载多份文档（引用关系，见 subject_documents），
 * 卡组可挂到学科维度实现跨文档出题与统计聚合。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("subjects")
public class Subject {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String name;
    private String description;
    private String color;
    private LocalDate targetExamDate;
    private String status; // ACTIVE / ARCHIVED
    private Integer isDefault; // 1=默认空间（兼容存量单文档模式）

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
