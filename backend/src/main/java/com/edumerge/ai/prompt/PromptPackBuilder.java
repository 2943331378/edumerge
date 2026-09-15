package com.edumerge.ai.prompt;

import com.edumerge.enums.ExamTrack;
import com.edumerge.enums.StudyMode;

/**
 * Prompt 装配器 — 根据 mode + track + subject 组装完整的 PromptPack
 */
public class PromptPackBuilder {

    private StudyMode studyMode;
    private ExamTrack examTrack;
    private String subjectType;

    private PromptPackBuilder() {}

    public static PromptPackBuilder forMode(String mode) {
        PromptPackBuilder builder = new PromptPackBuilder();
        builder.studyMode = StudyMode.from(mode);
        return builder;
    }

    public PromptPackBuilder withExamTrack(String track) {
        this.examTrack = ExamTrack.from(track);
        return this;
    }

    public PromptPackBuilder withSubjectType(String subjectType) {
        this.subjectType = subjectType;
        return this;
    }

    // ===== 测验 Prompt 装配 =====

    public String buildQuizPrompt(String sectionTitle, String keyConcepts,
                                   String pitfalls, String weight,
                                   String sectionId, int total) {
        if (studyMode == StudyMode.EXAM) {
            return buildExamQuizPrompt(sectionTitle, keyConcepts, pitfalls, weight, sectionId, total);
        }
        return null; // UNDERSTAND 使用现有 Generator 逻辑
    }

    private String buildExamQuizPrompt(String sectionTitle, String keyConcepts,
                                        String pitfalls, String weight,
                                        String sectionId, int total) {
        String trackStr = examTrack != null ? examTrack.name() : "CUSTOM";
        String trackLabel = ExamTrackRules.trackLabel(trackStr);
        String trackRules = ExamTrackRules.buildExamTrackRules(trackStr);
        String quota = ExamTrackRules.buildQuestionQuota(trackStr);

        return ExamPrompts.EXAM_QUIZ_TEMPLATE
                .replace("{TRACK_LABEL}", trackLabel)
                .replace("{TOTAL}", String.valueOf(total))
                .replace("{TRACK_RULES}", trackRules)
                .replace("{SUBJECT_RULES}", "")
                .replace("{SECTION_TITLE}", sectionTitle)
                .replace("{KEY_CONCEPTS}", keyConcepts)
                .replace("{PITFALLS}", pitfalls)
                .replace("{WEIGHT}", weight)
                .replace("{QUESTION_QUOTA}", quota)
                .replace("{SECTION_ID}", sectionId);
    }

    // ===== 闪卡 Prompt 装配 =====

    public String buildFlashcardPrompt(String sectionId, int count) {
        if (studyMode == StudyMode.EXAM) {
            return buildExamFlashcardPrompt(sectionId, count);
        }
        return null; // UNDERSTAND 使用现有 Generator 逻辑
    }

    private String buildExamFlashcardPrompt(String sectionId, int count) {
        String trackStr = examTrack != null ? examTrack.name() : "CUSTOM";
        String trackLabel = ExamTrackRules.trackLabel(trackStr);
        String trackRules = ExamTrackRules.buildExamTrackRules(trackStr);

        return ExamPrompts.EXAM_FLASHCARD_TEMPLATE
                .replace("{TRACK_LABEL}", trackLabel)
                .replace("{COUNT}", String.valueOf(count))
                .replace("{TRACK_RULES}", trackRules)
                .replace("{SECTION_ID}", sectionId);
    }

    // ===== 笔记 Prompt 装配 =====

    public String buildNotePrompt(String sectionTitle) {
        if (studyMode == StudyMode.EXAM) {
            return buildExamNotePrompt(sectionTitle);
        }
        return null;
    }

    private String buildExamNotePrompt(String sectionTitle) {
        String trackStr = examTrack != null ? examTrack.name() : "CUSTOM";
        String trackLabel = ExamTrackRules.trackLabel(trackStr);
        return ExamPrompts.EXAM_NOTE_TEMPLATE
                .replace("{TRACK_LABEL}", trackLabel)
                .replace("{COMMON_RULES}", MathFormatRules.RULES)
                .replace("{章节名}", sectionTitle);
    }

    // ===== 辅助方法 =====

    /** 获取 EXAM 模式的默认温度 */
    public static double examTemperature() {
        return 0.15;
    }

    /** 获取 EXAM 模式闪卡温度 */
    public static double examFlashcardTemperature() {
        return 0.15;
    }

    /** 是否启用记忆型卡片 (公基/政治) */
    public boolean allowMemoryCards() {
        return studyMode == StudyMode.EXAM
                && examTrack != null
                && examTrack.allowMemoryCards();
    }
}
