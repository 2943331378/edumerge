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

    private SectionCoverage getByDocAndSection(Long docId, String sectionId) {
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
