package com.edumerge.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 文档章节掌握度 — 按 document_outlines 章节树聚合当前用户的测验与闪卡数据。
 *
 * 口径：
 * - 题目/闪卡只统计 sectionId 命中大纲节点的记录；未标章节的记录计入 unmapped*，不均摊、不伪造。
 * - 父章包含子章：子章的每道题/每张卡同时计入所有祖先章节，但同一题在同一章只计一次。
 * - 每题取最新一次 QUIZ 作答结果；REVIEW（错题回顾）不计入。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ChapterMasteryResponse {

    private Long docId;
    private String docName;
    /** 是否存在大纲（无大纲时 chapters 为空） */
    private boolean hasOutline;
    /** 文档下测验题总数 */
    private long totalQuestions;
    /** 其中已作答（有最新作答记录）的题数 */
    private long answeredQuestions;
    /** 未标章节（或章节不在大纲中）的题数，不计入任何章节 */
    private long unmappedQuestions;
    /** 未标章节（或章节不在大纲中）的闪卡数，不计入任何章节 */
    private long unmappedCards;
    /** 章节树（根节点列表） */
    private List<ChapterNode> chapters;

    @Data
    @Builder
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ChapterNode {
        private String sectionId;
        private String title;
        private int level;
        /** 本章（含子章）题目数 */
        private long questionCount;
        /** 本章（含子章）已作答题数 */
        private long answered;
        /** 已作答中答错的题数 */
        private long wrong;
        /** 正确率 0-100；未作答时为 null */
        private Double accuracy;
        /** 本章（含子章）ACTIVE 闪卡数 */
        private long cardCount;
        /** 其中到期待复习的闪卡数 */
        private long dueCards;
        /**
         * NO_QUESTIONS 暂无测验题 | NOT_PRACTICED 未练习 |
         * LEARNING 练习中（未全部答对或正确率 &lt; 80） | MASTERED 已掌握（全部作答且正确率 ≥ 80）
         */
        private String status;
        private List<ChapterNode> children;
    }
}
