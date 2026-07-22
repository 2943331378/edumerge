package com.edumerge.enums;

/**
 * 学习模式枚举 — 理解模式(现有) vs 应试模式(新增)
 */
public enum StudyMode {
    UNDERSTAND,
    EXAM;

    public static StudyMode from(String s) {
        if (s == null || s.isBlank()) return UNDERSTAND;
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            return UNDERSTAND;
        }
    }
}
