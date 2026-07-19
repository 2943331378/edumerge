package com.edumerge.agent;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent 共享状态 — 跨 Diagnostician/Planner/Tutor 传递
 * 每次请求新建实例，非单例
 */
public class AgentState {

    private Long userId;
    private String runId;
    private String trigger;
    private String currentStep;
    private List<ConceptWeakness> weaknesses = new ArrayList<>();
    private LearningPlan learningPlan;
    private String error;
    private int iteration;

    // 掌握度缓存 (概念ID → {total, correct, score})
    private java.util.Map<Long, MasterySnapshot> masterySnapshot = new java.util.HashMap<>();

    public boolean hasWeakConcepts() {
        return weaknesses != null && !weaknesses.isEmpty();
    }

    public void incrementIteration() { iteration++; }

    // --- getters/setters ---

    public Long getUserId() { return userId; }
    public void setUserId(Long v) { userId = v; }

    public String getRunId() { return runId; }
    public void setRunId(String v) { runId = v; }

    public String getTrigger() { return trigger; }
    public void setTrigger(String v) { trigger = v; }

    public String getCurrentStep() { return currentStep; }
    public void setCurrentStep(String v) { currentStep = v; }

    public List<ConceptWeakness> getWeaknesses() { return weaknesses; }
    public void setWeaknesses(List<ConceptWeakness> v) { weaknesses = v; }

    public LearningPlan getLearningPlan() { return learningPlan; }
    public void setLearningPlan(LearningPlan v) { learningPlan = v; }

    public String getError() { return error; }
    public void setError(String v) { error = v; }

    public int getIteration() { return iteration; }

    public java.util.Map<Long, MasterySnapshot> getMasterySnapshot() { return masterySnapshot; }
    public void setMasterySnapshot(java.util.Map<Long, MasterySnapshot> v) { masterySnapshot = v; }

    public static final int MAX_ITERATIONS = 10;

    // --- 内嵌类型 ---

    public record ConceptWeakness(
            Long conceptId,
            String conceptName,
            double masteryScore,
            int downstreamImpact,
            List<Long> downstreamIds,
            String errorPattern
    ) {}

    public record MasterySnapshot(int totalAttempts, int correctCount, double score) {}

    public record LearningPlan(
            java.util.List<StudyPlanItem> items,
            String generatedAt
    ) {}

    public record StudyPlanItem(
            Long conceptId,
            String conceptName,
            String explanation,
            int estimatedMinutes,
            int priority
    ) {}
}
