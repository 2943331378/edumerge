package com.edumerge.dto;

import lombok.Data;

/** subjectId 与 docId 二选一：subjectId 优先（学科级综合笔记），原样保留字符串解析 */
@Data
public class NoteStreamRequest {

    private String subjectId;

    private String docId;

    private String requirements;

    private String sectionContext;

    private Integer startChunk;

    private Integer endChunk;

    private String studyMode;

    private String examTrack;
}
