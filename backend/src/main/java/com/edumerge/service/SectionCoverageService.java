package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.dto.SectionCoverageResponse;
import com.edumerge.dto.SectionCoverageResponse.SectionItem;
import com.edumerge.dto.SectionCoverageResponse.Summary;
import com.edumerge.entity.SectionCoverage;
import com.edumerge.enums.CoverageStatus;
import com.edumerge.mapper.SectionCoverageMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 章节覆盖进度服务 — 管理 section_coverage 表的 CRUD
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SectionCoverageService {

    private final SectionCoverageMapper coverageMapper;
    private final ObjectMapper objectMapper;

    /** 获取文档的所有章节覆盖 */
    public SectionCoverageResponse getSections(Long docId) {
        List<SectionCoverage> rows = coverageMapper.selectList(
                new LambdaQueryWrapper<SectionCoverage>()
                        .eq(SectionCoverage::getDocId, docId)
                        .orderByAsc(SectionCoverage::getSectionId));

        List<SectionItem> items = new ArrayList<>();
        for (SectionCoverage row : rows) {
            List<String> concepts = parseJsonList(row.getKeyConceptsJson());
            items.add(SectionItem.builder()
                    .sectionId(row.getSectionId())
                    .title(row.getSectionTitle())
                    .level(row.getLevel())
                    .weight(row.getWeight())
                    .startChunk(row.getStartChunk())
                    .endChunk(row.getEndChunk())
                    .keyConcepts(concepts)
                    .quizCount(row.getQuizCount())
                    .quizTarget(row.getQuizTarget())
                    .cardCount(row.getCardCount())
                    .cardTarget(row.getCardTarget())
                    .status(row.getStatus())
                    .mastery(row.getMastery())
                    .build());
        }

        long ready = rows.stream().filter(r -> "READY".equals(r.getStatus())).count();
        double coverage = rows.isEmpty() ? 0
                : (double) rows.stream().filter(r -> !"PENDING".equals(r.getStatus())).count() / rows.size();

        return SectionCoverageResponse.builder()
                .sections(items)
                .summary(Summary.builder()
                        .totalSections(rows.size())
                        .readySections((int) ready)
                        .overallCoverage(Math.round(coverage * 100.0) / 100.0)
                        .build())
                .build();
    }

    /**
     * 从已有大纲 JSON 回填所有章节的 section_coverage 行。
     * 遍历大纲 section 树，仅为叶子节点（无 children）创建覆盖行。
     */
    @SuppressWarnings("unchecked")
    public int initFromOutline(Long docId, Long userId, String outlineJson) {
        try {
            Map<String, Object> outline = objectMapper.readValue(outlineJson, Map.class);
            Object sectionsObj = outline.get("sections");
            if (!(sectionsObj instanceof List<?> sections)) return 0;
            int count = 0;
            for (Object sec : sections) {
                if (sec instanceof Map<?, ?> sm) {
                    count += traverseOutline((Map<String, Object>) sm, docId, userId);
                }
            }
            log.info("Section coverage 从大纲初始化完成: docId={}, 共 {} 节", docId, count);
            return count;
        } catch (Exception e) {
            log.warn("从大纲初始化 section_coverage 失败: docId={}, error={}", docId, e.getMessage());
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private int traverseOutline(Map<String, Object> section, Long docId, Long userId) {
        List<?> children = (List<?>) section.get("children");
        if (children == null || children.isEmpty()) {
            String id = (String) section.get("id");
            if (id != null) {
                String title = (String) section.get("title");
                int level = section.get("level") instanceof Number n ? n.intValue() : 1;
                String weight = (String) section.getOrDefault("weight", "normal");
                int startChunk = section.get("startChunk") instanceof Number n ? n.intValue() : 0;
                int endChunk = section.get("endChunk") instanceof Number n ? n.intValue() : 0;
                List<String> keyConcepts = new ArrayList<>();
                Object conceptsObj = section.get("key_concepts");
                if (conceptsObj instanceof List<?> cl) {
                    for (Object c : cl) { if (c instanceof String s) keyConcepts.add(s); }
                }
                String difficulty = (String) section.getOrDefault("difficulty", "medium");
                int quizTarget = difficulty.equals("hard") ? 20 : difficulty.equals("easy") ? 8 : 15;
                int cardTarget = quizTarget + 5;
                initCoverage(docId, userId, id, title != null ? title : id,
                        level, weight, startChunk, endChunk, keyConcepts, quizTarget, cardTarget);
                return 1;
            }
            return 0;
        }
        int count = 0;
        for (Object child : children) {
            if (child instanceof Map<?, ?> cm) {
                count += traverseOutline((Map<String, Object>) cm, docId, userId);
            }
        }
        return count;
    }

    private java.util.List<String> emptyList() { return new ArrayList<>(); }

    /** 初始化章节覆盖行 (从大纲 section 创建) */
    public void initCoverage(Long docId, Long userId, String sectionId,
                             String title, int level, String weight,
                             int startChunk, int endChunk,
                             List<String> keyConcepts,
                             int quizTarget, int cardTarget) {
        // 幂等: 已存在则跳过
        if (coverageMapper.selectCount(new LambdaQueryWrapper<SectionCoverage>()
                .eq(SectionCoverage::getDocId, docId)
                .eq(SectionCoverage::getSectionId, sectionId)) > 0) {
            return;
        }

        SectionCoverage sc = SectionCoverage.builder()
                .docId(docId)
                .userId(userId)
                .sectionId(sectionId)
                .sectionTitle(title)
                .level(level)
                .weight(weight != null ? weight : "normal")
                .startChunk(startChunk)
                .endChunk(endChunk)
                .keyConceptsJson(toJson(keyConcepts))
                .quizTarget(Math.max(1, quizTarget))
                .cardTarget(Math.max(1, cardTarget))
                .quizCount(0)
                .cardCount(0)
                .status("PENDING")
                .mastery(0)
                .build();
        coverageMapper.insert(sc);
        log.info("Section coverage initialized: docId={}, sectionId={}, quizTarget={}, cardTarget={}",
                docId, sectionId, quizTarget, cardTarget);
    }

    /** 锁定章节状态为 GENERATING (防并发) */
    public boolean lockForGeneration(Long docId, String sectionId) {
        SectionCoverage sc = getByDocAndSection(docId, sectionId);
        if (sc == null) return false;
        if ("GENERATING".equals(sc.getStatus())) return false;
        sc.setStatus("GENERATING");
        coverageMapper.updateById(sc);
        return true;
    }

    /** 更新章节覆盖计数 (生成完成后调用) */
    public void updateCounts(Long docId, String sectionId, int quizDelta, int cardDelta,
                              String newStatus, List<String> coveredConcepts) {
        SectionCoverage sc = getByDocAndSection(docId, sectionId);
        if (sc == null) return;

        sc.setQuizCount(sc.getQuizCount() + quizDelta);
        sc.setCardCount(sc.getCardCount() + cardDelta);
        sc.setStatus(newStatus != null ? newStatus : computeStatus(sc));

        if (coveredConcepts != null && !coveredConcepts.isEmpty()) {
            List<String> existing = parseJsonList(sc.getCoveredConceptsJson());
            existing.addAll(coveredConcepts);
            sc.setCoveredConceptsJson(toJson(existing));
        }

        sc.setLastGeneratedAt(LocalDateTime.now());
        coverageMapper.updateById(sc);
    }

    /** 解锁状态 (生成失败时) */
    public void unlockCoverage(Long docId, String sectionId, String status) {
        SectionCoverage sc = getByDocAndSection(docId, sectionId);
        if (sc == null) return;
        sc.setStatus(status != null ? status : "FAILED");
        coverageMapper.updateById(sc);
    }

    /**
     * 清理超时的 GENERATING 锁 (T2 fix)
     * 生成超过 10 分钟仍为 GENERATING 状态的行自动重置为 PARTIAL
     */
    public int cleanupStaleLocks() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(10);
        List<SectionCoverage> stale = coverageMapper.selectList(
                new LambdaQueryWrapper<SectionCoverage>()
                        .eq(SectionCoverage::getStatus, "GENERATING")
                        .lt(SectionCoverage::getUpdatedAt, cutoff));
        int count = 0;
        for (SectionCoverage sc : stale) {
            sc.setStatus("PARTIAL");
            coverageMapper.updateById(sc);
            count++;
        }
        if (count > 0) {
            log.warn("Cleaned up {} stale GENERATING locks", count);
        }
        return count;
    }

    public SectionCoverage getByDocAndSection(Long docId, String sectionId) {
        return coverageMapper.selectOne(new LambdaQueryWrapper<SectionCoverage>()
                .eq(SectionCoverage::getDocId, docId)
                .eq(SectionCoverage::getSectionId, sectionId));
    }

    private String computeStatus(SectionCoverage sc) {
        int totalTarget = sc.getQuizTarget() + sc.getCardTarget();
        int totalCount = sc.getQuizCount() + sc.getCardCount();
        if (totalCount >= totalTarget * 0.9) return "READY";
        if (totalCount >= totalTarget * 0.6) return "PARTIAL";
        return "PARTIAL";
    }

    private String toJson(Object obj) {
        try { return objectMapper.writeValueAsString(obj); } catch (Exception e) { return "[]"; }
    }

    private List<String> parseJsonList(String json) {
        if (json == null || json.isBlank()) return new ArrayList<>();
        try { return objectMapper.readValue(json, new TypeReference<List<String>>() {}); }
        catch (Exception e) { return new ArrayList<>(); }
    }
}
