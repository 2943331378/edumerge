package com.edumerge.dto;

import lombok.Data;

/**
 * 共用的 AI 内容生成请求 — 闪卡 / 测验
 */
@Data
public class GenerateRequest {

    private String docId;
    private String docUuid;
    private String sessionId;
    private String sectionContext;
    private String startChunk;
    private String endChunk;

    // ===== EXAM 模式扩展字段 =====
    /** UNDERSTAND | EXAM, 可空=文档默认 */
    private String studyMode;

    /** KAOYAN_ZHUANYE|KAOGONG_GONGJI|..., 仅 EXAM 有效 */
    private String examTrack;

    /** 大纲节点 id, 如 s1-2 */
    private String sectionId;

    /** 目标产量, EXAM 默认按 track */
    private Integer targetCount;

    /** true=章节覆盖策略(忽略全局 Top-K), 仅 EXAM */
    private Boolean coverageMode;

    /** 题型配额, 如 {"SINGLE":12,"MULTI":4,"FILL_BLANK":4}, 可空=服务端按 track 决定 */
    private java.util.Map<String, Integer> quota;

    // ===== 学科空间扩展字段 =====
    /** 学科空间 ID；有值时走学科级生成（跨文档扇出），docId/docUuid/sessionId 忽略 */
    private Long subjectId;

    // ===== 错题变式扩展字段（仅文档模式）=====
    /** true=基于本文档真实错题生成同考点变式题；docUuid/sessionId/sectionContext/startChunk/endChunk 在此模式被忽略（服务端自行读取） */
    private Boolean variateFromErrors;

    /** 种子错题 quizId（可选，1~5 道，须全部属于当前用户本文档错题本）；缺省=服务端自动选取同章节未掌握的高频错题 */
    private java.util.List<Long> errorQuizIds;
}
