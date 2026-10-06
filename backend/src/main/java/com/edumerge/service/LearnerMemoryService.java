package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.dto.UpdatePreferencesRequest;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.LearnerMemory;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.LearnerMemoryMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class LearnerMemoryService {

    private final LearnerMemoryMapper mapper;
    private final ObjectMapper objectMapper;

    public LearnerMemoryService(LearnerMemoryMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    // ═══════ CRUD ═══════

    @Transactional(readOnly = true)
    public List<LearnerMemory> listByUser(Long userId, Long docId) {
        LambdaQueryWrapper<LearnerMemory> wrapper = new LambdaQueryWrapper<LearnerMemory>()
                .eq(LearnerMemory::getUserId, userId)
                .orderByDesc(LearnerMemory::getCreatedAt);
        if (docId != null) {
            wrapper.and(w -> w.eq(LearnerMemory::getDocId, docId).or().isNull(LearnerMemory::getDocId));
        }
        return mapper.selectList(wrapper);
    }

    @Transactional
    public void softDelete(Long id) {
        LearnerMemory record = mapper.selectById(id);
        if (record == null) return;
        record.setDeleted(1);
        mapper.updateById(record);
        log.info("记忆已删除: id={}, kind={}", id, record.getKind());
    }

    // ═══════ 自动写入钩子 ═══════

    /**
     * 测验提交后: 分析错题, 写入 WEAK 记忆
     */
    @Transactional
    public void onQuizAttempt(QuizAttempt attempt) {
        if (attempt.getAnswerDetails() == null) return;
        try {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> details = objectMapper.readValue(attempt.getAnswerDetails(), List.class);
            int total = details.size();
            long wrongCount = details.stream().filter(d -> !parseCorrect(d.get("correct"))).count();
            if (wrongCount == 0) return;

            double accuracy = total > 0 ? (double) (total - wrongCount) / total * 100 : 0;
            String content = String.format("测验正确率仅%.0f%%（%d/%d题答对）", accuracy, total - wrongCount, total);
            if (attempt.getSubjectId() != null) {
                content += "（学科综合测验）";
            } else if (attempt.getDeckId() != null) {
                content += String.format("，知识单元 #%d", attempt.getDeckId());
            }
            upsertWeak(attempt.getUserId(), attempt.getDocId(), content,
                    String.format("quizAttemptId=%d, scorePercent=%.1f", attempt.getId(), attempt.getScorePercent()));
        } catch (Exception e) {
            log.warn("解析答题详情失败, 跳过 WEAK 记忆写入: {}", e.getMessage());
        }
    }

    /**
     * 闪卡 review quality ≤ 2: 写入 WEAK 记忆
     */
    @Transactional
    public void onWeakCard(Long userId, Flashcard card, int quality) {
        String qualityLabel = switch (quality) {
            case 1 -> "忘了";
            case 2 -> "模糊";
            default -> "困难";
        };
        String content = String.format("卡片「%s」自评=%s，需加强记忆", truncate(card.getQuestion(), 80), qualityLabel);
        upsertWeak(userId, card.getDocId(), content,
                String.format("flashcardId=%d, quality=%d, easeFactor=%.2f", card.getId(), quality,
                        card.getEaseFactor() != null ? card.getEaseFactor() : 2.5));
    }

    /**
     * 用户点击"无帮助": 写入 FACT 记忆 (含反馈原因)
     */
    @Transactional
    public void onNegativeFeedback(ChatHistory record) {
        String content = String.format("用户对回答不满意: 「%s」", truncate(record.getQuery(), 100));
        if (record.getFeedbackReason() != null && !record.getFeedbackReason().isBlank()) {
            content += " — 原因: " + truncate(record.getFeedbackReason(), 200);
        }
        upsert(record.getUserId(), null, "FACT", content,
                String.format("chatHistoryId=%d", record.getId()));
    }

    // ═══════ 记忆摘要 (Agent 上下文注入) ═══════

    /**
     * 生成 ≤500 字的记忆摘要, 供 Agent System Prompt 注入
     */
    public String getMemorySummary(Long userId, Long docId) {
        List<LearnerMemory> memories = listByUser(userId, docId);
        if (memories.isEmpty()) return "";

        // 去重: 取每个 kind 最近 5 条
        Map<String, List<LearnerMemory>> grouped = memories.stream()
                .collect(Collectors.groupingBy(LearnerMemory::getKind, LinkedHashMap::new, Collectors.toList()));

        StringBuilder sb = new StringBuilder();
        for (var entry : grouped.entrySet()) {
            String kind = entry.getKey();
            String kindLabel = switch (kind) {
                case "WEAK" -> "薄弱";
                case "PREF" -> "偏好";
                case "FACT" -> "事实";
                case "GOAL" -> "目标";
                default -> kind;
            };
            List<LearnerMemory> items = entry.getValue().stream().limit(5).toList();
            for (LearnerMemory m : items) {
                sb.append("- [").append(kindLabel).append("] ").append(m.getContent()).append("\n");
            }
        }

        // 截断到 500 字
        String result = sb.toString();
        if (result.length() > 500) result = result.substring(0, 497) + "...";
        return result;
    }

    // ═══════ 偏好读写 ═══════

    /**
     * 读取用户偏好 (defaultMode / detailLevel)
     */
    public Map<String, String> getPreferences(Long userId) {
        List<LearnerMemory> prefs = mapper.selectList(
                new LambdaQueryWrapper<LearnerMemory>()
                        .eq(LearnerMemory::getUserId, userId)
                        .eq(LearnerMemory::getKind, "PREF")
                        .orderByDesc(LearnerMemory::getCreatedAt));
        Map<String, String> result = new LinkedHashMap<>();
        result.put("defaultMode", "EXPLAIN");
        result.put("detailLevel", "standard");
        for (LearnerMemory p : prefs) {
            if (p.getContent().contains("detailLevel")) {
                result.put("detailLevel", extractValue(p.getContent(), "detailLevel", "standard"));
            }
            if (p.getContent().contains("defaultMode")) {
                result.put("defaultMode", extractValue(p.getContent(), "defaultMode", "EXPLAIN"));
            }
        }
        return result;
    }

    /**
     * 更新用户偏好
     */
    @Transactional
    public void updatePreferences(Long userId, UpdatePreferencesRequest prefs) {
        if (prefs.getDefaultMode() != null) {
            upsert(userId, null, "PREF",
                    "defaultMode=" + prefs.getDefaultMode() + "，用户偏好此教学模式", null);
        }
        if (prefs.getDetailLevel() != null) {
            upsert(userId, null, "PREF",
                    "detailLevel=" + prefs.getDetailLevel() + "，用户偏好此详细程度", null);
        }
        log.info("偏好已更新: userId={}, defaultMode={}, detailLevel={}",
                userId, prefs.getDefaultMode(), prefs.getDetailLevel());
    }

    // ═══════ 内部工具 ═══════

    /** 去重写入 WEAK 类型 */
    private void upsertWeak(Long userId, Long docId, String content, String evidence) {
        upsert(userId, docId, "WEAK", content, evidence);
    }

    /** 去重写入: 相同 userId+kind+content 存在则跳过 */
    private void upsert(Long userId, Long docId, String kind, String content, String evidence) {
        long exists = mapper.selectCount(
                new LambdaQueryWrapper<LearnerMemory>()
                        .eq(LearnerMemory::getUserId, userId)
                        .eq(docId != null, LearnerMemory::getDocId, docId)
                        .eq(LearnerMemory::getKind, kind)
                        .eq(LearnerMemory::getContent, content));
        if (exists > 0) return;

        LearnerMemory memory = LearnerMemory.builder()
                .userId(userId)
                .docId(docId)
                .kind(kind)
                .content(content)
                .evidence(evidence)
                .deleted(0)
                .build();
        mapper.insert(memory);
        log.info("记忆写入: userId={}, kind={}, content={}", userId, kind, truncate(content, 60));
    }

    private boolean parseCorrect(Object correctObj) {
        if (correctObj instanceof Boolean b) return b;
        return "true".equals(String.valueOf(correctObj));
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }

    private String extractValue(String content, String key, String defaultValue) {
        int idx = content.indexOf(key + "=");
        if (idx < 0) return defaultValue;
        int start = idx + key.length() + 1;
        int end = content.indexOf(",", start);
        if (end < 0) end = content.indexOf("，", start);
        if (end < 0) end = content.length();
        return content.substring(start, end).trim();
    }
}
