package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 学科-文档关联（多对多，引用而非复制）。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("subject_documents")
public class SubjectDocument {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long subjectId;
    private Long documentId;
    private Integer sortOrder;
    private LocalDateTime addedAt;
}
