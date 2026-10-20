package com.edumerge.service;

import java.util.List;

/**
 * 文档下游依赖登记表 —— 删除文档时"哪些表要跟着清、哪些要留"的唯一真相。
 *
 * <p>存在的理由：文档删除以前是 {@code DocumentService.delete()} 里 12 段手写删除，
 * 而库里有 21 张表引用文档。漏一张不会立刻报错，只会慢慢积累孤儿数据
 * （父行是<b>软删除</b>，所以外键 {@code ON DELETE CASCADE} 永远不会触发 ——
 * 别指望数据库兜底）。
 *
 * <p>配套测试 {@code DocumentDependencyCoverageTest} 会解析 {@code schema.sql}：
 * 任何带 {@code doc_id}/{@code document_id} 列的新表，只要没在本登记表里明确表态
 * （级联清理 或 显式保留+理由），构建立刻失败。这样"新增关联表忘记清理"
 * 从"上线后偶发的孤儿数据"变成"提 PR 时就红"。
 */
public final class DocumentDependencyRegistry {

    /** 清理方式 */
    public enum Kind {
        /** 软删除（实体有 deleted 字段，MyBatis-Plus 会转成 UPDATE deleted=1） */
        CASCADE_SOFT,
        /** 物理删除（实体没有 deleted 字段） */
        CASCADE_HARD,
        /** 刻意保留（如审计日志），必须在 note 写明理由 */
        RETAINED
    }

    /**
     * @param table 数据库物理表名
     * @param kind  清理方式
     * @param note  为什么这样处理（RETAINED 必填理由）
     */
    public record Dependency(String table, Kind kind, String note) {
        public static Dependency soft(String table) {
            return new Dependency(table, Kind.CASCADE_SOFT, null);
        }

        public static Dependency hard(String table) {
            return new Dependency(table, Kind.CASCADE_HARD, null);
        }
    }

    /**
     * 顺序要求：孙子表 → 子表 → 父表。
     * <p>注：当前全部为软删除，外键顺序不强制；但保持"先叶子"顺序，
     * 未来若某些表改为物理删除（真触发 FK 约束）不会踩坑。
     */
    public static final List<Dependency> DEPENDENCIES = List.of(
            // ===== 卡片域 =====
            Dependency.hard("flashcard_review_logs"),   // 无 deleted 字段，且依赖 flashcards
            Dependency.soft("flashcards"),
            // ===== 测验域 =====
            Dependency.soft("quiz_attempts"),
            Dependency.soft("quizzes"),
            // ===== 笔记 / 图谱 =====
            Dependency.hard("study_notes"),
            Dependency.soft("mind_maps"),
            Dependency.soft("flow_notes"),
            // ===== 卡片组（卡片/测验的父级容器）=====
            Dependency.soft("card_decks"),
            // ===== 对话域（消息 → 线程 → 会话）=====
            Dependency.soft("chat_history"),
            Dependency.soft("conversations"),
            Dependency.soft("sessions"),
            // ===== 文档自身派生物 =====
            Dependency.soft("document_outlines"),
            Dependency.hard("document_chunks"),          // 无 deleted 字段，且被 Milvus 向量一一对应
            Dependency.soft("section_coverage"),
            Dependency.soft("learner_memory"),
            Dependency.soft("essay_submissions"),
            // ===== 演示文稿（页先于文稿）=====
            Dependency.soft("slide_pages"),
            Dependency.soft("slides"),
            // ===== 讲解文稿（场景先于文稿）=====
            Dependency.soft("lecture_scenes"),
            Dependency.soft("lectures"),
            // ===== 关联表（多对多）=====
            Dependency.hard("subject_documents"),
            Dependency.hard("concept_documents"),
            // ===== 学习计划条目（按文档排的任务）=====
            Dependency.soft("study_plan_items"),
            // ===== 刻意保留 =====
            new Dependency("auto_prepare_logs", Kind.RETAINED,
                    "自动准备审计日志：doc_id 仅作追溯线索（无外键），删除文档后仍应保留"),
            new Dependency("usage_events", Kind.RETAINED,
                    "AI 成本流水：doc_id 仅作归因线索（无外键），属财务审计数据，"
                            + "删除文档后必须保留——否则历史成本账单会出现缺口")
    );

    /** 需要在删除文档时清理的表（不含 RETAINED） */
    public static List<String> cascadedTables() {
        return DEPENDENCIES.stream()
                .filter(d -> d.kind() != Kind.RETAINED)
                .map(Dependency::table)
                .toList();
    }

    public static boolean isManaged(String table) {
        return DEPENDENCIES.stream().anyMatch(d -> d.table().equals(table));
    }

    private DocumentDependencyRegistry() {
    }
}
