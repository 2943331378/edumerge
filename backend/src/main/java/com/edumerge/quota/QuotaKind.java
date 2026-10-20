package com.edumerge.quota;

/**
 * 配额计量单位（成本权重）。
 *
 * <p><b>为什么不用「调用次数」</b>：v1 的配额按次数计——1 次闲聊和 1 次讲解文稿（内部 4~11 次
 * 模型调用、输出数万 token）等价。同一份配额下，用户点什么都可能让成本差几十倍，
 * 这样的配额<b>无法定价</b>：既不能据此设月卡价格，也不能据此算毛利。
 *
 * <p><b>权重的含义</b>：以「1 轮导师对话」为 1 credit（约 ¥0.011，DeepSeek 输入 ¥2/M + 输出 ¥8/M），
 * 其余动作按典型 token 消耗折算。权重是<b>可定价的相对单位</b>，不是精确账单；
 * 真实成本由 {@code usage_events} 的 token 明细事后校准（见 UsageMeter）。
 *
 * <p>权重可在 {@code app.quota.weights.*} 覆盖，模型降价/涨价时只改配置不改代码。
 */
public enum QuotaKind {

    /** 导师对话 1 轮 */
    CHAT(1),

    /** 生成闪卡一批（约 20 张） */
    CARD_GEN(4),

    /** 生成测验 / 章节出题 */
    QUIZ_GEN(5),

    /** 大纲生成 */
    OUTLINE_GEN(4),

    /** 思维导图 */
    MINDMAP_GEN(6),

    /** 流程笔记 */
    FLOW_NOTE_GEN(6),

    /** 学习笔记 / 讲义总结 */
    NOTE_GEN(8),

    /** 作文批改 */
    ESSAY_GRADE(8),

    /** 组卷（模考） */
    EXAM_GEN(10),

    /** 知识图谱 */
    KNOWLEDGE_GRAPH_GEN(12),

    /** 学习计划 */
    STUDY_PLAN_GEN(12),

    /** 学习诊断 Agent（多工具规划，内部多次模型调用） */
    AGENT_RUN(25),

    /** AI 资料生成（大纲 + 多章节） */
    DOC_GEN(15),

    /** 演示文稿（多页，逐页调用） */
    SLIDE_GEN(30),

    /** 讲解文稿（大纲 + 逐场景） */
    LECTURE_GEN(40),

    /** 未归类的模型调用（兜底，不应出现在生产中） */
    UNKNOWN(2);

    private final int defaultWeight;

    QuotaKind(int defaultWeight) {
        this.defaultWeight = defaultWeight;
    }

    public int defaultWeight() {
        return defaultWeight;
    }

    /** 是否属于「重成本能力」——Free 层可单独锁掉（能力墙，而非数量墙） */
    public boolean isPremiumFeature() {
        return this == LECTURE_GEN || this == SLIDE_GEN;
    }
}
