package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.agent.*;
import com.edumerge.entity.*;
import com.edumerge.mapper.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

@Slf4j
@Service
public class AgentService {

    @Autowired
    private AgentOrchestrator orchestrator;

    @Autowired
    private AgentStateStore stateStore;

    @Autowired
    private ConceptMasteryMapper conceptMasteryMapper;

    @Autowired
    private KnowledgeConceptMapper conceptMapper;

    @Autowired
    private ConceptRelationshipMapper relationMapper;

    @Autowired
    private ObjectMapper objectMapper;

    /** 根据 runId 查询运行状态 */
    public AgentRunState getRunState(Long userId, String runId) {
        return stateStore.findByRunId(userId, runId);
    }

    public AgentRunState triggerDiagnose(Long userId, String trigger) {
        AgentRunState active = stateStore.findActive(userId);
        if (active != null) {
            log.info("Agent 已在运行中: userId={}", userId);
            return active;
        }

        AgentState state = new AgentState();
        state.setUserId(userId);
        state.setTrigger(trigger);

        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                orchestrator.run(state);
            } catch (Exception e) {
                log.error("Agent run 异常: userId={}", userId, e);
            }
        });

        return stateStore.findActive(userId);
    }

    /** 获取最新推荐 — 从 concept_mastery 表读取薄弱概念 */
    public List<Map<String, Object>> getRecommendations(Long userId) {
        List<ConceptMastery> masteryList = conceptMasteryMapper.selectList(
                new LambdaQueryWrapper<ConceptMastery>()
                        .eq(ConceptMastery::getUserId, userId)
                        .lt(ConceptMastery::getMasteryScore, 0.80)
                        .orderByAsc(ConceptMastery::getMasteryScore));

        if (masteryList.isEmpty()) {
            // 尝试从 agent_run_state 加载
            AgentRunState last = stateStore.loadLast(userId);
            if (last != null && "COMPLETED".equals(last.getStatus())
                    && last.getStateJson() != null) {
                try {
                    AgentState state = objectMapper.readValue(
                            last.getStateJson(), AgentState.class);
                    if (state.getWeaknesses() != null) {
                        return buildResponse(state.getWeaknesses());
                    }
                } catch (Exception e) {
                    log.debug("解析 AgentState 失败: {}", e.getMessage());
                }
            }
            return List.of();
        }

        // 计算下游影响数
        Map<Long, Integer> downstreamCount = new HashMap<>();
        List<ConceptRelationship> relations = relationMapper.selectList(
                new LambdaQueryWrapper<ConceptRelationship>()
                        .eq(ConceptRelationship::getRelationshipType, "PREREQUISITE"));
        for (var r : relations) {
            downstreamCount.merge(r.getConceptIdA(), 1, Integer::sum);
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (var cm : masteryList) {
            KnowledgeConcept concept = conceptMapper.selectById(cm.getConceptId());
            if (concept == null) continue;
            int impact = downstreamCount.getOrDefault(cm.getConceptId(), 0);
            double priority = (1 - cm.getMasteryScore()) * impact;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("conceptId", cm.getConceptId());
            item.put("conceptName", concept.getName());
            item.put("masteryScore", Math.round(cm.getMasteryScore() * 100) / 100.0);
            item.put("downstreamImpact", impact);
            item.put("priorityScore", Math.round(priority * 100) / 100.0);
            item.put("explanation", buildExplanation(concept.getName(),
                    cm.getMasteryScore(), impact));
            item.put("estimatedMinutes", Math.max(15, (int)((1 - cm.getMasteryScore()) * 60)));
            result.add(item);
        }

        result.sort((a, b) -> Double.compare(
                (Double) b.get("priorityScore"), (Double) a.get("priorityScore")));
        return result;
    }

    private List<Map<String, Object>> buildResponse(
            List<AgentState.ConceptWeakness> weaknesses) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (var w : weaknesses) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("conceptId", w.conceptId());
            item.put("conceptName", w.conceptName());
            item.put("masteryScore", Math.round(w.masteryScore() * 100) / 100.0);
            item.put("downstreamImpact", w.downstreamImpact());
            item.put("errorPattern", w.errorPattern() != null ? w.errorPattern() : "未分类");
            item.put("explanation", buildExplanation(w.conceptName(),
                    w.masteryScore(), w.downstreamImpact()));
            item.put("estimatedMinutes", Math.max(15, (int)((1 - w.masteryScore()) * 60)));
            result.add(item);
        }
        result.sort((a, b) -> Double.compare(
                (Double) b.get("downstreamImpact"), (Double) a.get("downstreamImpact")));
        return result;
    }

    private String buildExplanation(String name, double score, int impact) {
        if (score < 0.4) {
            return name + " 掌握度仅 " + Math.round(score * 100) + "%，建议优先复习";
        }
        if (impact >= 2) {
            return name + " 是 " + impact + " 个下游概念的前置知识，建议巩固";
        }
        return name + " 掌握度 " + Math.round(score * 100) + "%，可以加强";
    }
}
