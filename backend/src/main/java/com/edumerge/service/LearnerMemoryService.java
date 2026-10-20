package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.common.exception.BusinessException;
import com.edumerge.common.result.ResultCode;
import com.edumerge.dto.ChatContextResponse;
import com.edumerge.dto.UpdatePreferencesRequest;
import com.edumerge.entity.ChatHistory;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.LearnerMemory;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.LearnerMemoryMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
public class LearnerMemoryService {

    /** 来源溯源白名单：evidence 中仅这三个主键可被解析为来源 */
    private static final List<String> EVIDENCE_ID_KEYS =
            List.of("quizAttemptId", "flashcardId", "chatHistoryId");
    private static final int MAX_SOURCE_ITEMS = 5;
    private static final String SRC_QUIZ = "QUIZ_ATTEMPT";
    private static final String SRC_FLASHCARD = "FLASHCARD";
    private static final String SRC_CHAT = "CHAT_HISTORY";
    private static final String STATUS_AVAILABLE = "AVAILABLE";
    private static final String STATUS_SOURCE_DELETED = "SOURCE_DELETED";
    private static final String STATUS_NO_SOURCE = "NO_SOURCE";

    private final LearnerMemoryMapper mapper;
    private final ObjectMapper objectMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final FlashcardMapper flashcardMapper;
    private final ChatHistoryMapper chatHistoryMapper;
    private final QuizMapper quizMapper;

    public LearnerMemoryService(LearnerMemoryMapper mapper, ObjectMapper objectMapper,
                                QuizAttemptMapper quizAttemptMapper, FlashcardMapper flashcardMapper,
                                ChatHistoryMapper chatHistoryMapper, QuizMapper quizMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.flashcardMapper = flashcardMapper;
        this.chatHistoryMapper = chatHistoryMapper;
        this.quizMapper = quizMapper;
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
        // @TableLogic 字段不能靠 updateById(setDeleted) 更新；使用 MyBatis-Plus 的逻辑删除入口。
        mapper.deleteById(id);
        log.info("记忆已删除: id={}, kind={}", id, record.getKind());
    }

    /** 仅允许删除当前用户的记忆；不存在/已删除/他人的记忆统一 404（不泄漏存在性） */
    @Transactional
    public void deleteOwned(Long userId, Long memoryId) {
        requireOwned(userId, memoryId);
        softDelete(memoryId);
    }

    // ═══════ A2 记忆透明: 来源溯源 ═══════

    /**
     * 查看记忆依据。记忆本身必须属于当前用户（否则 404）；来源实体再按自身 userId 校验，
     * 来源缺失/不属于该用户统一返回 SOURCE_DELETED，不回显任何他人内容。
     */
    @Transactional(readOnly = true)
    public ChatContextResponse.MemorySourceResponse resolveSource(Long userId, Long memoryId) {
        LearnerMemory memory = requireOwned(userId, memoryId);
        EvidenceRef ref = parseEvidence(memory.getEvidence());
        if (ref == null) {
            return ChatContextResponse.MemorySourceResponse.builder()
                    .memoryId(memoryId).status(STATUS_NO_SOURCE)
                    .summary("这条记忆没有可追溯的原始记录")
                    .docId(memory.getDocId()).items(List.of()).build();
        }
        return switch (ref.key()) {
            case "quizAttemptId" -> resolveQuizSource(userId, memory, ref.id());
            case "flashcardId" -> resolveFlashcardSource(userId, memory, ref);
            default -> resolveChatSource(userId, memory, ref.id());
        };
    }

    private LearnerMemory requireOwned(Long userId, Long memoryId) {
        LearnerMemory memory = memoryId == null ? null : mapper.selectById(memoryId);
        if (memory == null || Integer.valueOf(1).equals(memory.getDeleted())
                || userId == null || !userId.equals(memory.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND.getCode(), "记忆不存在或已删除");
        }
        return memory;
    }

    private ChatContextResponse.MemorySourceResponse resolveQuizSource(Long userId, LearnerMemory memory, long attemptId) {
        QuizAttempt attempt = quizAttemptMapper.selectById(attemptId);
        if (attempt == null || !userId.equals(attempt.getUserId())) {
            return sourceGone(memory, SRC_QUIZ);
        }
        String scoreText = attempt.getScorePercent() != null ? String.format("%.0f%%", attempt.getScorePercent()) : "—";
        String summary = String.format("正确率 %s（%s/%s 题答对）",
                scoreText, attempt.getCorrectCount(), attempt.getTotalQuestions());

        List<Map<String, Object>> wrong = new ArrayList<>();
        for (Map<String, Object> d : parseDetails(attempt.getAnswerDetails())) {
            if (!parseBool(d.get("correct"))) {
                wrong.add(d);
                if (wrong.size() >= MAX_SOURCE_ITEMS) break;
            }
        }
        List<Long> ids = wrong.stream().map(d -> parseLongQuietly(d.get("quizId")))
                .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, Quiz> quizMap = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Quiz q : quizMapper.selectBatchIds(ids)) {
                if (userId.equals(q.getUserId())) quizMap.put(q.getId(), q);
            }
        }
        List<ChatContextResponse.SourceItem> items = new ArrayList<>();
        for (Map<String, Object> d : wrong) {
            Object sel = d.get("selectedAnswer");
            if (sel == null) sel = d.get("selected");
            Long qid = parseLongQuietly(d.get("quizId"));
            Quiz quiz = qid != null ? quizMap.get(qid) : null;
            items.add(ChatContextResponse.SourceItem.builder()
                    .prompt(quiz != null ? truncate(quiz.getQuestion(), 200) : "（题目已删除或不可访问）")
                    .answer(sel != null ? truncate(String.valueOf(sel), 100) : "未作答")
                    .reference(quiz != null ? truncate(quiz.getAnswer(), 100) : null)
                    .note(quiz != null ? truncate(quiz.getExplanation(), 200) : null)
                    .build());
        }
        return ChatContextResponse.MemorySourceResponse.builder()
                .memoryId(memory.getId()).sourceType(SRC_QUIZ).status(STATUS_AVAILABLE)
                .summary(summary).sourceCreatedAt(attempt.getCreatedAt())
                .docId(attempt.getDocId() != null ? attempt.getDocId() : memory.getDocId())
                .items(items).build();
    }

    private ChatContextResponse.MemorySourceResponse resolveFlashcardSource(Long userId, LearnerMemory memory, EvidenceRef ref) {
        Flashcard card = flashcardMapper.selectById(ref.id());
        if (card == null || !userId.equals(card.getUserId())) {
            return sourceGone(memory, SRC_FLASHCARD);
        }
        String quality = ref.raw().getOrDefault("quality", "");
        return ChatContextResponse.MemorySourceResponse.builder()
                .memoryId(memory.getId()).sourceType(SRC_FLASHCARD).status(STATUS_AVAILABLE)
                .summary("卡片自评：" + qualityLabel(quality)).sourceCreatedAt(memory.getCreatedAt())
                .docId(card.getDocId() != null ? card.getDocId() : memory.getDocId())
                .items(List.of(ChatContextResponse.SourceItem.builder()
                        .prompt(truncate(card.getQuestion(), 200))
                        .reference(truncate(card.getAnswer(), 300))
                        .note(truncate(card.getExplanation(), 200))
                        .build()))
                .build();
    }

    private ChatContextResponse.MemorySourceResponse resolveChatSource(Long userId, LearnerMemory memory, long historyId) {
        ChatHistory record = chatHistoryMapper.selectById(historyId);
        if (record == null || !userId.equals(record.getUserId())) {
            return sourceGone(memory, SRC_CHAT);
        }
        boolean unhelpful = record.getIsHelpful() != null && record.getIsHelpful() == 0;
        return ChatContextResponse.MemorySourceResponse.builder()
                .memoryId(memory.getId()).sourceType(SRC_CHAT).status(STATUS_AVAILABLE)
                .summary(unhelpful ? "用户反馈：此回答无帮助" : "来自一次导师对话")
                .sourceCreatedAt(record.getCreatedAt())
                .docId(memory.getDocId())
                .items(List.of(ChatContextResponse.SourceItem.builder()
                        .prompt(truncate(record.getQuery(), 200))
                        .answer(truncate(record.getResponse(), 300))
                        .note(truncate(record.getFeedbackReason(), 200))
                        .build()))
                .build();
    }

    private ChatContextResponse.MemorySourceResponse sourceGone(LearnerMemory memory, String sourceType) {
        return ChatContextResponse.MemorySourceResponse.builder()
                .memoryId(memory.getId()).sourceType(sourceType).status(STATUS_SOURCE_DELETED)
                .summary("原始记录已删除，仅保留这条记忆")
                .docId(memory.getDocId()).items(List.of()).build();
    }

    /** evidence 解析结果：白名单主键 + 其余原始键值（仅用于展示，如 quality） */
    record EvidenceRef(String key, long id, Map<String, String> raw) {}

    /**
     * 严格解析 evidence（格式 "key=value, key=value"）。
     * 合法条件：恰好一个白名单主键，且值为正整数（≤18 位）；否则返回 null（视为无来源）。
     */
    static EvidenceRef parseEvidence(String evidence) {
        if (evidence == null || evidence.isBlank()) return null;
        Map<String, String> raw = new LinkedHashMap<>();
        for (String seg : evidence.split("[,，]")) {
            int eq = seg.indexOf('=');
            if (eq <= 0) continue;
            raw.put(seg.substring(0, eq).trim(), seg.substring(eq + 1).trim());
        }
        String foundKey = null;
        long foundId = 0;
        for (String key : EVIDENCE_ID_KEYS) {
            String v = raw.get(key);
            if (v == null) continue;
            if (foundKey != null) return null;
            if (!v.matches("[1-9]\\d{0,17}")) return null;
            foundKey = key;
            foundId = Long.parseLong(v);
        }
        return foundKey == null ? null : new EvidenceRef(foundKey, foundId, raw);
    }

    private List<Map<String, Object>> parseDetails(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            if (!(parsed instanceof List<?> rows)) return List.of();
            List<Map<String, Object>> details = new ArrayList<>();
            for (Object row : rows) {
                if (!(row instanceof Map<?, ?> raw)) continue;
                Map<String, Object> detail = new LinkedHashMap<>();
                raw.forEach((key, value) -> { if (key instanceof String s) detail.put(s, value); });
                details.add(detail);
            }
            return details;
        } catch (Exception e) {
            log.warn("答题详情解析失败, 来源按空处理: {}", e.getMessage());
            return List.of();
        }
    }

    private static boolean parseBool(Object o) {
        if (o instanceof Boolean b) return b;
        return "true".equals(String.valueOf(o));
    }

    private static Long parseLongQuietly(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o instanceof String s) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static String qualityLabel(String quality) {
        return switch (quality) {
            case "1" -> "忘了";
            case "2" -> "模糊";
            default -> "困难";
        };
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
                        .orderByAsc(LearnerMemory::getCreatedAt)
                        .orderByAsc(LearnerMemory::getId));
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
            replacePreference(userId, "defaultMode", prefs.getDefaultMode(), "用户偏好此教学模式");
        }
        if (prefs.getDetailLevel() != null) {
            replacePreference(userId, "detailLevel", prefs.getDetailLevel(), "用户偏好此详细程度");
        }
        log.info("偏好已更新: userId={}, defaultMode={}, detailLevel={}",
                userId, prefs.getDefaultMode(), prefs.getDetailLevel());
    }

    // ═══════ 内部工具 ═══════

    private void replacePreference(Long userId, String key, String value, String description) {
        // 偏好可反复切换，不能被历史同值记录的去重逻辑吞掉。
        mapper.delete(new LambdaQueryWrapper<LearnerMemory>()
                .eq(LearnerMemory::getUserId, userId).eq(LearnerMemory::getKind, "PREF")
                .likeRight(LearnerMemory::getContent, key + "="));
        upsert(userId, null, "PREF", key + "=" + value + "，" + description, null);
    }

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
