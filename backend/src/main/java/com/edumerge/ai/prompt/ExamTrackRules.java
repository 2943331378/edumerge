package com.edumerge.ai.prompt;

import com.edumerge.enums.ExamTrack;

/**
 * 考试赛道规则常量 — 按 track 注入命题规范与解析结构
 */
public final class ExamTrackRules {

    private ExamTrackRules() {}

    /** 按 examTrack 获取命题策略规则 */
    public static String buildExamTrackRules(String examTrack) {
        ExamTrack track = ExamTrack.from(examTrack);
        if (track == null) track = ExamTrack.CUSTOM;
        return switch (track) {
            case KAOYAN_ZHUANYE -> """
                    # 专业课策略
                    - 结合 SUBJECT_RULES（算法/理论/医学等）
                    - 名词解释/简答：correctAnswer 用「要点列表」
                    - 选择/填空：紧扣定义、定理条件、对比辨析
                    - 覆盖 keyConcepts；high weight 章节提高应用/辨析比例
                    """;
            case KAOGONG_GONGJI -> """
                    # 公基策略
                    - 鼓励识记题：定义、时间、人物、法条要旨、机构职能
                    - 干扰项用「相近法条/相近历史事件/相近数据」构造
                    - 解析必须给记忆锚点（口诀、对比表一句话）
                    - cognitiveLevel 以 remember/understand 为主
                    """;
            case KAOGONG_XINGCE -> """
                    # 行测策略
                    - 优先识别材料属于：言语/数量/判断/资料 中的哪类
                    - 言语：逻辑填空注重搭配与语境；片段阅读注重主旨/意图/细节/推断
                    - 判断：图形/定义/类比/逻辑判断，干扰项贴近常见陷阱
                    - 数量/资料：给出可计算数据，答案必须可从材料算出；解析写步骤
                    - 禁止空泛时政评论题
                    - 题干风格贴近国考/省考：简洁、客观、少口语
                    """;
            case KAOGONG_SHENLUN -> """
                    # 申论策略
                    - 以材料阅读任务为主，不生成四选一常识题
                    - 题型：归纳概括、综合分析、提出对策、应用文要点提纲
                    - 每题输出 question(含作答要求字数) + correctAnswer(标准答案要点列表) + explanation(采分点+材料定位)
                    - 答案必须是要点句，不是长散文
                    """;
            case KAOYAN_ZHENGZHI -> """
                    # 考研政治策略
                    - 单选+多选并重；多选干扰项要「部分正确」
                    - 解析必须列出踩点关键词（阅卷采分点风格）
                    - 马原重原理对应；毛中特/史纲重时间线与表述准确性；思修重规范表述
                    - 禁止时政胡编；文档未出现的会议/文件名不得出现
                    """;
            case KAOYAN_ENGLISH -> """
                    # 考研英语策略
                    - 优先：词汇卡（词义+搭配+例句来自材料）、阅读理解题（细节/推理/主旨/态度/词义）
                    - 阅读题必须能在材料中定位；解析写「定位句意译 + 干扰项排除」
                    - 不生成与材料无关的作文模板题
                    """;
            case KAOYAN_MATH -> """
                    # 考研数学策略
                    - 题型：计算题（步骤）、选择题（概念/计算）
                    - 必须给出关键中间步骤；最终答案唯一可检验
                    - 强调适用条件与常见陷阱（漏讨论、符号错误）
                    - 禁止无数据硬考「谈谈理解」
                    """;
            case CUSTOM -> """
                    # 通用应试策略
                    - 单选 + 填空为主
                    - 紧扣文档定义、对比、应用
                    """;
        };
    }

    /** 按 examTrack 获取题型配额 (SINGLE:MULTI:FILL_BLANK:JUDGE) */
    public static String buildQuestionQuota(String examTrack) {
        ExamTrack track = ExamTrack.from(examTrack);
        if (track == null) track = ExamTrack.CUSTOM;
        return switch (track) {
            case KAOYAN_ZHENGZHI -> "SINGLE:12, MULTI:4, JUDGE:4";
            case KAOGONG_GONGJI -> "SINGLE:15, MULTI:5, FILL_BLANK:5";
            case KAOGONG_XINGCE -> "SINGLE:16, JUDGE:4";
            case KAOYAN_MATH -> "SINGLE:8, FILL_BLANK:4";
            case KAOGONG_SHENLUN -> "MATERIAL:8";
            case KAOYAN_ZHUANYE -> "SINGLE:12, FILL_BLANK:3";
            default -> "SINGLE:12, FILL_BLANK:3";
        };
    }

    /** Track 中文标签 */
    public static String trackLabel(String examTrack) {
        ExamTrack track = ExamTrack.from(examTrack);
        return track != null ? track.getLabel() : "通用考试";
    }
}
