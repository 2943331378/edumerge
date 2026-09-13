package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class DocumentResponse {
    private Long id;
    private String documentId;
    private String title;
    private String description;
    private String fileName;
    private Long fileSize;
    private String fileType;
    private String status;
    private String statusMessage;
    private Integer chunkCount;
    private Integer vectorCount;
    private Long folderId;
    private Integer archived;
    private String sourceType;
    private String visibility;
    private String yearLabel;
    private String category;
    /** 分享者用户名（仅广场列表填充） */
    private String ownerName;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
