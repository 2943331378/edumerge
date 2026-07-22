package com.edumerge.enums;

/**
 * 章节覆盖状态机
 */
public enum CoverageStatus {
    PENDING,
    GENERATING,
    PARTIAL,
    READY,
    FAILED;

    public static CoverageStatus from(String s) {
        if (s == null || s.isBlank()) return PENDING;
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            return PENDING;
        }
    }
}
