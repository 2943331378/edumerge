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
@TableName("documents")
public class Document {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("document_id")
    private String documentId;

    private Long userId;
    private String title;
    private String description;
    private String fileName;
    private Long fileSize;
    private String fileType;
    private String filePath;
    private String status;
    private String statusMessage;
    private Integer chunkCount;
    private Integer vectorCount;
    private Integer pageCount;
    private String subjectType;
    private String studyMode;
    private String examTrack;
    private java.time.LocalDate examDate;
    private String suggestedExamTrack;
    private String suggestedStudyMode;
    private Long folderId;
    private Integer archived;

    /** 来源: UPLOAD=用户上传 / OFFICIAL=官方资料 / AI_GENERATED=AI 生成 */
    private String sourceType;
    /** 可见性: PRIVATE / PUBLIC_PENDING / PUBLIC / REJECTED */
    private String visibility;
    /** 年份标签（考纲类资料版本化用） */
    private String yearLabel;
    /** 广场分类（如 408 / 数学二 / 公共课） */
    private String category;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
