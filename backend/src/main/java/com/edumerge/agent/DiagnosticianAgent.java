package com.edumerge.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.*;
import com.edumerge.mapper.*;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Diagnostician Agent — Phase 1 核心
 * 分析测验结果 → 计算概念掌握度 → 沿知识图谱传播薄弱信号 → 输出排序后的薄弱概念列表
 *
 * 并发安全: 每次 diagnose() 创建独立的本地状态，不共享可变字段
 */
@Slf4j
@Component
public class DiagnosticianAgent {

    @Autowired
    private QuizAttemptMapper quizAttemptMapper;

    @Autowired
    private QuizMapper quizMapper;

    @Autowired
    private ConceptDocumentMapper conceptDocMapper;

    @Autowired
    private KnowledgeConceptMapper conceptMapper;

    @Autowired
    private ConceptRelationshipMapper relationMapper;

    @Autowired
    private ConceptMasteryMapper conceptMasteryMapper;

    @Autowired
    @Qualifier("contentChatModel")
    private ChatModel chatModel;

    private static final int RECENT_DAYS = 30;
    private static final int MAX_PROPAGATION_DEPTH = 3;
    private static final double SPARSE_GRAPH_THRESHOLD = 0.30;
    private static final double MASTERY_THRESHOLD = 0.80;

    /** Phase 1 主入口 */
    public void diagnose(AgentState state) {
        state.setCurrentStep("DIAGNOSE");
        log.info("Diagnostician: userId={}, runId={}", state.getUserId(), state.getRunId());

        List<QuizAttempt> attempts = fetchRecentAttempts(state.getUserId(), RECENT_DAYS);
        if (attempts.isEmpty()) {
            state.setError("无最近测验数据");
            state.setCurrentStep("DONE");
            return;
        }

        Map<Long, AgentState.MasterySnapshot> mastery = computeMastery(attempts);
        state.setMasterySnapshot(mastery);

        List<AgentState.ConceptWeakness> weaknesses;
        if (hasEnoughEdges(mastery.keySet())) {
            Map<Long, Double> propagated = propagateWeakness(mastery);
            weaknesses = new ArrayList<>(rankWeakConcepts(propagated));
        } else {
            log.info("知识图谱边密度不足，降级为简单排序");
            weaknesses = new ArrayList<>(rankByMasteryOnly(mastery));
        }

        // 错误模式分类 (LLM, 可选)
        List<QuizAttempt> wrongAttempts = attempts.stream()
                .filter(a -> a.getScorePercent() != null && a.getScorePercent() < 80)
                .toList();
        if (!wrongAttempts.isEmpty()) {
            try {
                classifyErrorPatterns(weaknesses, wrongAttempts);
            } catch (Exception e) {
                log.warn("LLM 错误分类失败, 使用默认模式: {}", e.getMessage());
                for (var w : weaknesses) {
                    if (w.errorPattern() == null) {
                        // use reflection-free approach: create new record with default pattern
                        weaknesses.set(weaknesses.indexOf(w),
                                new AgentState.ConceptWeakness(
                                        w.conceptId(), w.conceptName(), w.masteryScore(),
                                        w.downstreamImpact(), w.downstreamIds(), "未分类"));
                    }
                }
            }
        }

        state.setWeaknesses(weaknesses);
        persistMastery(state.getUserId(), mastery);
        state.setCurrentStep("DONE");
        log.info("Diagnostician 完成: {} 个薄弱概念", weaknesses.size());
    }

    List<QuizAttempt> fetchRecentAttempts(Long userId, int days) {
        LocalDateTime since = LocalDateTime.now().minusDays(days);
        return quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getUserId, userId)
                        .ge(QuizAttempt::getCreatedAt, since)
                        .orderByDesc(QuizAttempt::getCreatedAt));
    }

    /**
     * 计算概念掌握度:
     * quiz_attempts.answer_details → quizId → quizzes → concept_id (优先)
     * 回退: quizzes.docId → concept_documents → concept_id
     */
    Map<Long, AgentState.MasterySnapshot> computeMastery(List<QuizAttempt> attempts) {
        Map<Long, int[]> conceptStats = new HashMap<>(); // conceptId → [total, correct]

        for (QuizAttempt attempt : attempts) {
            String details = attempt.getAnswerDetails();
            if (details == null || details.isBlank()) continue;

            try {
                List<Map<String, Object>> answerList = parseAnswerDetails(details);
                for (Map<String, Object> answer : answerList) {
                    Long quizId = toLong(answer.get("quizId"));
                    if (quizId == null) continue;

                    Quiz quiz = quizMapper.selectById(quizId);
                    if (quiz == null) continue;

                    Long conceptId = resolveConceptId(quiz);
                    if (conceptId == null) continue;

                    boolean correct = Boolean.TRUE.equals(answer.get("correct"));
                    int[] stats = conceptStats.computeIfAbsent(conceptId, k -> new int[2]);
                    stats[0]++;
                    if (correct) stats[1]++;
                }
            } catch (Exception e) {
                log.debug("解析 answer_details 失败: attemptId={}", attempt.getId());
            }
        }

        Map<Long, AgentState.MasterySnapshot> result = new LinkedHashMap<>();
        for (var entry : conceptStats.entrySet()) {
            int total = entry.getValue()[0];
            int correct = entry.getValue()[1];
            double score = total > 0 ? (double) correct / total : 0;
            result.put(entry.getKey(), new AgentState.MasterySnapshot(total, correct, score));
        }
        return result;
    }

    /** 优先用 quiz.concept_id, 回退到 concept_documents 关联 */
    private Long resolveConceptId(Quiz quiz) {
        if (quiz.getConceptId() != null) return quiz.getConceptId();

        List<ConceptDocument> cds = conceptDocMapper.selectList(
                new LambdaQueryWrapper<ConceptDocument>()
                        .eq(ConceptDocument::getDocId, quiz.getDocId())
                        .orderByDesc(ConceptDocument::getRelevanceScore)
                        .last("LIMIT 1"));
        if (!cds.isEmpty()) return cds.get(0).getConceptId();

        return null;
    }

    /**
     * 两阶段传播算法 (BFS, maxDepth=3)
     * 阶段1(反向): 找根因 — 如果 C 错误, C 的前置概念 A,B 降级
     * 阶段2(前向): 预测风险 — 如果 A 被降级, A 的下游概念也受影响
     */
    Map<Long, Double> propagateWeakness(Map<Long, AgentState.MasterySnapshot> mastery) {
        Map<Long, Double> scores = new HashMap<>();
        for (var entry : mastery.entrySet()) {
            scores.put(entry.getKey(), entry.getValue().score());
        }

        // 加载 prerequisite 边
        List<ConceptRelationship> allRelations = relationMapper.selectList(
                new LambdaQueryWrapper<ConceptRelationship>()
                        .eq(ConceptRelationship::getRelationshipType, "PREREQUISITE"));

        // 构建邻接表: target → [source1, source2, ...] (source 是前置知识)
        Map<Long, List<Long>> prerequisites = new HashMap<>();
        Map<Long, List<Long>> dependents = new HashMap<>();
        for (var r : allRelations) {
            prerequisites.computeIfAbsent(r.getConceptIdB(), k -> new ArrayList<>())
                    .add(r.getConceptIdA());
            dependents.computeIfAbsent(r.getConceptIdA(), k -> new ArrayList<>())
                    .add(r.getConceptIdB());
        }

        // 阶段1: 反向传播 (BFS, maxDepth=2)
        Set<Long> visited = new HashSet<>();
        Deque<long[]> queue = new ArrayDeque<>();
        for (var entry : mastery.entrySet()) {
            if (entry.getValue().score() < MASTERY_THRESHOLD) {
                queue.add(new long[]{entry.getKey(), 0});
            }
        }
        while (!queue.isEmpty()) {
            long[] cur = queue.poll();
            Long conceptId = cur[0];
            int depth = (int) cur[1];
            if (depth >= 2 || !visited.add(conceptId)) continue;

            List<Long> prereqs = prerequisites.get(conceptId);
            if (prereqs != null) {
                double avgFailedScore = mastery.containsKey(conceptId)
                        ? Math.max(0, mastery.get(conceptId).score() - 0.2) : 0.5;
                for (Long pre : prereqs) {
                    double current = scores.getOrDefault(pre, 1.0);
                    scores.put(pre, Math.min(current, avgFailedScore));
                    queue.add(new long[]{pre, depth + 1});
                }
            }
        }

        // 阶段2: 前向传播 (BFS, maxDepth=3)
        visited.clear();
        queue.clear();
        for (var entry : scores.entrySet()) {
            if (entry.getValue() < MASTERY_THRESHOLD && mastery.containsKey(entry.getKey())) {
                queue.add(new long[]{entry.getKey(), 0});
            }
        }
        while (!queue.isEmpty()) {
            long[] cur = queue.poll();
            Long conceptId = cur[0];
            int depth = (int) cur[1];
            if (depth >= 3 || !visited.add(conceptId)) continue;

            List<Long> deps = dependents.get(conceptId);
            if (deps != null) {
                double weakScore = scores.getOrDefault(conceptId, 0.5);
                for (Long dep : deps) {
                    double current = scores.getOrDefault(dep, 1.0);
                    scores.put(dep, Math.min(current, weakScore));
                    queue.add(new long[]{dep, depth + 1});
                }
            }
        }

        return scores;
    }

    List<AgentState.ConceptWeakness> rankWeakConcepts(Map<Long, Double> propagated) {
        // 计算每个概念的下游影响数
        Map<Long, Integer> downstreamCount = computeDownstreamCounts();

        return propagated.entrySet().stream()
                .filter(e -> e.getValue() < MASTERY_THRESHOLD)
                .map(e -> {
                    Long cid = e.getKey();
                    KnowledgeConcept concept = conceptMapper.selectById(cid);
                    String name = concept != null ? concept.getName() : "Unknown#" + cid;
                    int impact = downstreamCount.getOrDefault(cid, 0);
                    return new AgentState.ConceptWeakness(
                            cid, name, e.getValue(), impact,
                            getDownstreamIds(cid), null);
                })
                .sorted((a, b) -> Double.compare(
                        (1 - b.masteryScore()) * b.downstreamImpact(),
                        (1 - a.masteryScore()) * a.downstreamImpact()))
                .toList();
    }

    /** 降级: 仅按 masteryp 升序, 不传播 */
    private List<AgentState.ConceptWeakness> rankByMasteryOnly(
            Map<Long, AgentState.MasterySnapshot> mastery) {
        Map<Long, Integer> downstreamCount = computeDownstreamCounts();
        return mastery.entrySet().stream()
                .filter(e -> e.getValue().score() < MASTERY_THRESHOLD)
                .map(e -> {
                    Long cid = e.getKey();
                    KnowledgeConcept concept = conceptMapper.selectById(cid);
                    String name = concept != null ? concept.getName() : "Unknown#" + cid;
                    return new AgentState.ConceptWeakness(
                            cid, name, e.getValue().score(),
                            downstreamCount.getOrDefault(cid, 0),
                            getDownstreamIds(cid), null);
                })
                .sorted(Comparator.comparingDouble(AgentState.ConceptWeakness::masteryScore))
                .toList();
    }

    /** 判断知识图谱边密度 */
    private boolean hasEnoughEdges(Set<Long> conceptIds) {
        if (conceptIds.isEmpty()) return false;
        long edgeCount = relationMapper.selectCount(
                new LambdaQueryWrapper<ConceptRelationship>()
                        .eq(ConceptRelationship::getRelationshipType, "PREREQUISITE")
                        .in(ConceptRelationship::getConceptIdA, conceptIds));
        return (double) edgeCount / conceptIds.size() >= SPARSE_GRAPH_THRESHOLD;
    }

    private Map<Long, Integer> computeDownstreamCounts() {
        List<ConceptRelationship> relations = relationMapper.selectList(
                new LambdaQueryWrapper<ConceptRelationship>()
                        .eq(ConceptRelationship::getRelationshipType, "PREREQUISITE"));
        Map<Long, Integer> counts = new HashMap<>();
        for (var r : relations) {
            counts.merge(r.getConceptIdA(), 1, Integer::sum);
        }
        return counts;
    }

    private List<Long> getDownstreamIds(Long conceptId) {
        List<ConceptRelationship> relations = relationMapper.selectList(
                new LambdaQueryWrapper<ConceptRelationship>()
                        .eq(ConceptRelationship::getRelationshipType, "PREREQUISITE")
                        .eq(ConceptRelationship::getConceptIdA, conceptId));
        return relations.stream().map(ConceptRelationship::getConceptIdB).toList();
    }

    /** LLM 错误模式分类 */
    private void classifyErrorPatterns(List<AgentState.ConceptWeakness> weaknesses,
                                       List<QuizAttempt> wrongAttempts) {
        StringBuilder sb = new StringBuilder("以下为学生近期出错的题目:\n");
        int count = 0;
        for (var a : wrongAttempts) {
            if (a.getAnswerDetails() == null) continue;
            try {
                for (Map<String, Object> ans : parseAnswerDetails(a.getAnswerDetails())) {
                    if (Boolean.FALSE.equals(ans.get("correct")) && count < 15) {
                        Quiz quiz = quizMapper.selectById(toLong(ans.get("quizId")));
                        if (quiz != null) {
                            sb.append("- Q: ").append(quiz.getQuestion()).append("\n");
                            sb.append("  正确答案: ").append(quiz.getAnswer()).append("\n\n");
                            count++;
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        if (count == 0) return;

        String prompt = """
            你是学习诊断专家。分析以下错题，为每道题标注错误类型:
            概念混淆 | 计算错误 | 未掌握 | 粗心失误 | 审题不清
            仅输出 JSON 数组: [{"quizId":1,"errorType":"概念混淆"},...]

            %s""".formatted(sb);

        ChatResponse response = chatModel.chat(
                new SystemMessage("你是一个精准的学习诊断专家。仅输出JSON。"),
                new UserMessage(prompt));
        if (response == null || response.aiMessage() == null) return;

        // 简单解析, 不引入 jackson
        String text = response.aiMessage().text();
        Map<Long, String> quizErrorMap = parseErrorTypeJson(text);

        // 将分类结果映射到概念（最多数投票）
        Map<Long, Map<String, Integer>> conceptVotes = new HashMap<>();
        for (var a : wrongAttempts) {
            if (a.getAnswerDetails() == null) continue;
            try {
                for (Map<String, Object> ans : parseAnswerDetails(a.getAnswerDetails())) {
                    Long qid = toLong(ans.get("quizId"));
                    String errorType = quizErrorMap.get(qid);
                    if (errorType != null) {
                        Quiz quiz = quizMapper.selectById(qid);
                        if (quiz != null) {
                            Long cid = resolveConceptId(quiz);
                            if (cid != null) {
                                conceptVotes.computeIfAbsent(cid, k -> new HashMap<>())
                                        .merge(errorType, 1, Integer::sum);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}
        }

        for (var w : weaknesses) {
            Map<String, Integer> votes = conceptVotes.get(w.conceptId());
            if (votes != null && !votes.isEmpty()) {
                String top = votes.entrySet().stream()
                        .max(Map.Entry.comparingByValue()).get().getKey();
                weaknesses.set(weaknesses.indexOf(w),
                        new AgentState.ConceptWeakness(
                                w.conceptId(), w.conceptName(), w.masteryScore(),
                                w.downstreamImpact(), w.downstreamIds(), top));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseAnswerDetails(String json) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(json, new com.fasterxml.jackson.core.type.TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private Long toLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try { return Long.parseLong(s); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    /** 简单解析 LLM 返回的错误类型 JSON */
    private Map<Long, String> parseErrorTypeJson(String raw) {
        Map<Long, String> result = new HashMap<>();
        // 提取 [{quizId:1,errorType:"概念混淆"},...]
        int idx = 0;
        while ((idx = raw.indexOf("{", idx)) >= 0) {
            int end = raw.indexOf("}", idx);
            if (end < 0) break;
            String obj = raw.substring(idx, end + 1);
            Long quizId = extractJsonLong(obj, "quizId");
            String errorType = extractJsonString(obj, "errorType");
            if (quizId != null && errorType != null) {
                result.put(quizId, errorType);
            }
            idx = end + 1;
        }
        return result;
    }

    private Long extractJsonLong(String obj, String key) {
        return toLong(extractJsonValue(obj, key));
    }

    private String extractJsonString(String obj, String key) {
        String v = extractJsonValue(obj, key);
        if (v != null) {
            v = v.replaceAll("^\"|\"$", "").trim();
        }
        return v;
    }

    private String extractJsonValue(String obj, String key) {
        int ki = obj.indexOf("\"" + key + "\"");
        if (ki < 0) return null;
        int colon = obj.indexOf(":", ki + key.length() + 2);
        if (colon < 0) return null;
        int comma = obj.indexOf(",", colon);
        if (comma < 0) comma = obj.length();
        return obj.substring(colon + 1, comma).trim();
    }

    /** 持久化掌握度到 concept_mastery 表 */
    private void persistMastery(Long userId, Map<Long, AgentState.MasterySnapshot> mastery) {
        for (var entry : mastery.entrySet()) {
            Long conceptId = entry.getKey();
            var snap = entry.getValue();
            try {
                ConceptMastery existing = conceptMasteryMapper.selectOne(
                        new LambdaQueryWrapper<ConceptMastery>()
                                .eq(ConceptMastery::getUserId, userId)
                                .eq(ConceptMastery::getConceptId, conceptId));
                if (existing != null) {
                    existing.setTotalAttempts(snap.totalAttempts());
                    existing.setCorrectCount(snap.correctCount());
                    existing.setMasteryScore(snap.score());
                    existing.setLastAttemptAt(LocalDateTime.now());
                    conceptMasteryMapper.updateById(existing);
                } else {
                    ConceptMastery cm = ConceptMastery.builder()
                            .userId(userId).conceptId(conceptId)
                            .totalAttempts(snap.totalAttempts())
                            .correctCount(snap.correctCount())
                            .masteryScore(snap.score())
                            .lastAttemptAt(LocalDateTime.now())
                            .build();
                    conceptMasteryMapper.insert(cm);
                }
            } catch (Exception e) {
                log.warn("保存掌握度失败: userId={}, conceptId={}", userId, conceptId);
            }
        }
    }
}
