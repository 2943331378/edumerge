package com.edumerge.enums;

public enum TutorMode {
    EXPLAIN,
    SOCRATIC,
    EXAM;

    public static TutorMode from(String s) {
        if (s == null || s.isBlank()) return EXPLAIN;
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            return EXPLAIN;
        }
    }
}
