package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("mind_maps")
public class MindMap {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long docId;

    /** 学科空间 ID（学科级导图为该学科，docId 为 NULL） */
    private Long subjectId;

    private Long deckId;
    private String content;

    /** JSON: [{heading, technique, code, mistake, examRef}] */
    private String nodeData;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
