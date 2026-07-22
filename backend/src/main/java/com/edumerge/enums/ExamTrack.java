package com.edumerge.enums;

/**
 * 考试赛道枚举 — 考公/考研细分方向
 */
public enum ExamTrack {
    KAOYAN_ZHUANYE("考研专业课"),
    KAOGONG_GONGJI("考公公基"),
    KAOGONG_XINGCE("考公行测"),
    KAOGONG_SHENLUN("考公申论"),
    KAOYAN_ZHENGZHI("考研政治"),
    KAOYAN_ENGLISH("考研英语"),
    KAOYAN_MATH("考研数学"),
    CUSTOM("自定义考试");

    private final String label;

    ExamTrack(String label) { this.label = label; }

    public String getLabel() { return label; }

    /** 默认章节命题产量 */
    public int defaultQuizTarget() {
        return switch (this) {
            case KAOGONG_GONGJI -> 25;
            case KAOGONG_XINGCE -> 20;
            case KAOYAN_ZHENGZHI -> 20;
            case KAOYAN_ZHUANYE -> 15;
            case KAOYAN_MATH -> 12;
            case KAOGONG_SHENLUN -> 8;
            default -> 15;
        };
    }

    /** 默认闪卡产量 */
    public int defaultCardTarget() {
        return switch (this) {
            case KAOGONG_GONGJI -> 30;
            case KAOYAN_ZHENGZHI -> 25;
            case KAOYAN_ENGLISH -> 15;
            default -> 20;
        };
    }

    /** 是否鼓励记忆型卡片 (公基/政治允许定义题) */
    public boolean allowMemoryCards() {
        return switch (this) {
            case KAOGONG_GONGJI, KAOYAN_ZHENGZHI -> true;
            default -> false;
        };
    }

    public static ExamTrack from(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 中文标签 */
    public static ExamTrack fromLabel(String label) {
        for (ExamTrack t : values()) {
            if (t.label.equals(label)) return t;
        }
        return null;
    }
}
