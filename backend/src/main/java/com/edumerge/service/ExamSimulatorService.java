package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.edumerge.dto.CreateExamSessionRequest;
import com.edumerge.dto.ExamSessionResponse;
import com.edumerge.dto.SubmitExamRequest;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Document;
import com.edumerge.entity.ExamSession;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.CardDeckMapper;
import com.edumerge.mapper.ExamSessionMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 全真模考服务 — 组卷 + 判分 + 考后分析
 */
@Slf4j
@Service
public class ExamSimulatorService {

    private final ExamSessionMapper examSessionMapper;
    private final QuizMapper quizMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final CardDeckMapper cardDeckMapper;
    private final DocumentService documentService;
    private final CardDeckService cardDeckService;
    private final ObjectMapper objectMapper;

    @Autowired
    public ExamSimulatorService(ExamSessionMapper examSessionMapper,
                                QuizMapper quizMapper,
                                QuizAttemptMapper quizAttemptMapper,
                                CardDeckMapper cardDeckMapper,
                                DocumentService documentService,
                                CardDeckService cardDeckService,
                                ObjectMapper objectMapper) {
        this.examSessionMapper = examSessionMapper;
        this.quizMapper = quizMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.cardDeckMapper = cardDeckMapper;
        this.documentService = documentService;
        this.cardDeckService = cardDeckService;
        this.objectMapper = objectMapper;
    }

    // ═══════ 创建模考 ═══════

    @Transactional
    public ExamSessionResponse create(Long userId, CreateExamSessionRequest req) {
        int count = req.getCount() != null ? req.getCount() : 20;
        int minutes = req.getMinutes() != null ? req.getMinutes() : 30;

        // 1. 收集题目池
        List<Quiz> pool = collectPool(userId, req.getDocIds());
        if (pool.isEmpty()) {
            throw new IllegalArgumentException("没有可用的题目，请先生成测验题");
        }

        // 2. 组卷
        int targetCount = Math.min(count, pool.size());
        Set<Long> weakDeckIds = getWeakDeckIds(userId, pool);
        List<Quiz> selected = assembleExam(pool, targetCount, weakDeckIds);

        // 3. 创建会话
        String title = String.format("全真模考 · %d 题 · %d 分钟", selected.size(), minutes);
        ExamSession session = ExamSession.builder()
                .userId(userId)
                .title(title)
                .totalQuestions(selected.size())
                .timeLimitMinutes(minutes)
                // 组卷快照: 交卷时校验作答集合，防止只交会做的题刷分
                .quizIdsJson(toJson(selected.stream().map(Quiz::getId).toList()))
                .status("IN_PROGRESS")
                .createdAt(LocalDateTime.now())
                .build();
        examSessionMapper.insert(session);
        log.info("模考会话已创建: id={}, userId={}, count={}", session.getId(), userId, selected.size());

        // 考试阶段不下发正确答案/解析
        return buildResponse(session, selected, null, false);
    }

    // ═══════ 提交作答 ═══════

    @Transactional
    public ExamSessionResponse submit(Long sessionId, Long userId, SubmitExamRequest req) {
        ExamSession session = getAndVerify(sessionId, userId);
        if (!"IN_PROGRESS".equals(session.getStatus())) {
            throw new IllegalArgumentException("模考已提交，不可重复提交");
        }

        // 幂等抢占: 原子更新 IN_PROGRESS → SUBMITTED，并发/重复提交只有一个能成功
        int claimed = examSessionMapper.update(null, new LambdaUpdateWrapper<ExamSession>()
                .eq(ExamSession::getId, sessionId)
                .eq(ExamSession::getStatus, "IN_PROGRESS")
                .set(ExamSession::getStatus, "SUBMITTED"));
        if (claimed == 0) {
            throw new IllegalArgumentException("模考已提交，不可重复提交");
        }
        if (req.getAnswers() == null || req.getAnswers().isEmpty()) {
            throw new IllegalArgumentException("作答列表不能为空");
        }

        // 组卷快照校验: 作答必须恰好覆盖快照题目（老数据无快照时退化为宽松校验）
        List<Long> snapshot = parseSnapshot(session.getQuizIdsJson());
        Map<Long, String> selectedMap = new HashMap<>();
        for (SubmitExamRequest.ExamAnswerDto ans : req.getAnswers()) {
            if (ans.getQuizId() != null) selectedMap.put(ans.getQuizId(), ans.getSelected());
        }
        if (!snapshot.isEmpty()) {
            // 快照保留组卷顺序，比对时转 Set
            if (!selectedMap.keySet().equals(new HashSet<>(snapshot))) {
                throw new IllegalArgumentException("作答不完整或包含无效题目，请检查后重试");
            }
        }

        // 1. 批量查题（仅限快照/提交范围内）
        List<Long> quizIds = snapshot.isEmpty()
                ? new ArrayList<>(selectedMap.keySet())
                : new ArrayList<>(snapshot);
        Map<Long, Quiz> quizMap = new HashMap<>();
        if (!quizIds.isEmpty()) {
            List<Quiz> quizzes = quizMapper.selectBatchIds(quizIds);
            for (Quiz q : quizzes) {
                quizMap.put(q.getId(), q);
            }
        }

        // 2. 逐题判分: 以快照为准，缺失作答按错处理
        int totalCorrect = 0;
        int total = 0;
        List<Map<String, Object>> answerResults = new ArrayList<>();
        List<Quiz> scoredQuizzes = new ArrayList<>();
        Map<Long, Boolean> correctMap = new LinkedHashMap<>();

        for (Long qid : quizIds) {
            Quiz quiz = quizMap.get(qid);
            if (quiz == null) continue; // 题已删除则跳过
            String selected = selectedMap.getOrDefault(qid, "");

            boolean correct = scoreOne(quiz, selected);
            total++;
            if (correct) totalCorrect++;
            correctMap.put(quiz.getId(), correct);
            scoredQuizzes.add(quiz);

            Map<String, Object> ar = new LinkedHashMap<>();
            ar.put("quizId", quiz.getId());
            ar.put("selected", selected);
            ar.put("correct", correct);
            answerResults.add(ar);
        }

        if (total == 0) {
            throw new IllegalArgumentException("没有有效题目可判分");
        }

        // 3. 计算正确率
        BigDecimal scorePercent = BigDecimal.valueOf(totalCorrect)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);

        // 4. 生成报告
        Map<String, Object> report = buildReport(scoredQuizzes, req.getAnswers(), correctMap, totalCorrect, total);

        // 5. 更新会话
        session.setAnswersJson(toJson(answerResults));
        session.setScorePercent(scorePercent);
        session.setReportJson(toJson(report));
        session.setStatus("SUBMITTED");
        session.setSubmittedAt(LocalDateTime.now());
        examSessionMapper.updateById(session);
        log.info("模考已提交: id={}, score={}%", sessionId, scorePercent);

        // 6. 构建响应（已交卷，含答案与报告）
        ExamSessionResponse resp = buildResponse(session, null, null, true);
        resp.setAnswers(answerResults);
        resp.setScorePercent(scorePercent);
        resp.setReport(report);
        resp.setStatus("SUBMITTED");
        resp.setSubmittedAt(session.getSubmittedAt());
        return resp;
    }

    // ═══════ 查询 ═══════

    @Transactional(readOnly = true)
    public ExamSessionResponse getById(Long sessionId, Long userId) {
        ExamSession session = getAndVerify(sessionId, userId);
        List<Map<String, Object>> answers = null;
        List<Quiz> quizzes = null;

        if ("SUBMITTED".equals(session.getStatus()) && session.getAnswersJson() != null) {
            // 从 answersJson 反查题目
            answers = fromJson(session.getAnswersJson(), new TypeReference<List<Map<String, Object>>>() {});
            if (answers != null) {
                List<Long> quizIds = answers.stream()
                        .map(a -> parseLong(a.get("quizId")))
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
                if (!quizIds.isEmpty()) {
                    quizzes = quizMapper.selectBatchIds(quizIds);
                }
            }
        } else if ("IN_PROGRESS".equals(session.getStatus())) {
            // 续考: 按组卷快照顺序返回题目（不含答案），前端刷新后可继续作答
            List<Long> snapshot = parseSnapshot(session.getQuizIdsJson());
            if (!snapshot.isEmpty()) {
                Map<Long, Quiz> byId = new HashMap<>();
                for (Quiz q : quizMapper.selectBatchIds(snapshot)) {
                    byId.put(q.getId(), q);
                }
                // 按快照顺序重排（selectBatchIds 不保证顺序，S2 修复）
                quizzes = snapshot.stream().map(byId::get).filter(Objects::nonNull).toList();
            }
        }

        Map<String, Object> report = null;
        if (session.getReportJson() != null) {
            report = fromJson(session.getReportJson(), new TypeReference<Map<String, Object>>() {});
        }

        // 未交卷不下发答案/解析
        boolean includeAnswer = "SUBMITTED".equals(session.getStatus());
        ExamSessionResponse resp = buildResponse(session, quizzes, answers, includeAnswer);
        resp.setReport(report);
        return resp;
    }

    @Transactional
    public List<ExamSessionResponse> listHistory(Long userId, int limit) {
        // limit 上限保护，避免一次拉全量
        int safeLimit = Math.min(Math.max(limit, 1), 50);
        List<ExamSession> sessions = examSessionMapper.selectList(
                new LambdaQueryWrapper<ExamSession>()
                        .eq(ExamSession::getUserId, userId)
                        .orderByDesc(ExamSession::getCreatedAt)
                        .last("LIMIT " + safeLimit));

        // 过期未交卷会话自动置为 ABANDONED（createdAt + 时长 + 30 分钟宽限），并从列表隐藏
        LocalDateTime now = LocalDateTime.now();
        List<ExamSession> visible = new ArrayList<>();
        for (ExamSession s : sessions) {
            if ("IN_PROGRESS".equals(s.getStatus()) && s.getCreatedAt() != null) {
                int limitMin = s.getTimeLimitMinutes() != null ? s.getTimeLimitMinutes() : 30;
                if (s.getCreatedAt().plusMinutes(limitMin + 30L).isBefore(now)) {
                    s.setStatus("ABANDONED");
                    examSessionMapper.updateById(s);
                    log.info("模考会话因超时置为 ABANDONED: id={}", s.getId());
                    continue;
                }
            }
            visible.add(s);
        }
        return visible.stream()
                .map(s -> buildResponse(s, null, null, false))
                .toList();
    }

    // ═══════ 删除 ═══════

    @Transactional
    public void delete(Long sessionId, Long userId) {
        ExamSession session = getAndVerify(sessionId, userId);
        examSessionMapper.deleteById(session.getId());
        log.info("模考已删除: id={}", sessionId);
    }

    // ═══════ 内部: 题目池收集 ═══════

    private List<Quiz> collectPool(Long userId, List<Long> docIds) {
        List<Quiz> pool = new ArrayList<>();
        if (docIds == null || docIds.isEmpty()) {
            List<Document> docs = documentService.listByUserId(userId);
            for (Document doc : docs) {
                pool.addAll(listActiveQuizzes(doc.getId()));
            }
        } else {
            for (Long docId : docIds) {
                documentService.verifyOwnership(docId);
                pool.addAll(listActiveQuizzes(docId));
            }
        }
        return pool;
    }

    private List<Quiz> listActiveQuizzes(Long docId) {
        return quizMapper.selectList(
                new LambdaQueryWrapper<Quiz>()
                        .eq(Quiz::getDocId, docId)
                        .eq(Quiz::getStatus, "ACTIVE")
                        .last("LIMIT 500"));
    }

    // ═══════ 内部: 组卷算法 ═══════

    /**
     * 按难度分桶(easy=1-2, medium=3, hard=4-5, 空归 medium) 后组卷,
     * 配额 easy:medium:hard = 3:5:2, 薄弱 deck 优先(每 deck 最多 1/3 配额)
     */
    private List<Quiz> assembleExam(List<Quiz> pool, int targetCount, Set<Long> weakDeckIds) {
        List<Quiz> easy = new ArrayList<>();
        List<Quiz> medium = new ArrayList<>();
        List<Quiz> hard = new ArrayList<>();

        for (Quiz q : pool) {
            int d = q.getDifficulty() != null ? q.getDifficulty() : 3;
            if (d <= 2) easy.add(q);
            else if (d == 3) medium.add(q);
            else hard.add(q);
        }

        int easyQuota = targetCount * 3 / 10;
        int hardQuota = targetCount * 2 / 10;
        int mediumQuota = targetCount - easyQuota - hardQuota;

        Set<Long> usedIds = new HashSet<>();
        List<Quiz> selected = new ArrayList<>();
        List<Quiz> easyPicked = pickFromBucket(easy, easyQuota, weakDeckIds, usedIds);
        List<Quiz> medPicked = pickFromBucket(medium, mediumQuota, weakDeckIds, usedIds);
        List<Quiz> hardPicked = pickFromBucket(hard, hardQuota, weakDeckIds, usedIds);

        selected.addAll(easyPicked);
        selected.addAll(medPicked);
        selected.addAll(hardPicked);

        usedIds.addAll(selected.stream().map(Quiz::getId).collect(Collectors.toSet()));

        // 不足量从剩余池中补齐
        int shortfall = targetCount - selected.size();
        if (shortfall > 0) {
            for (Quiz q : pool) {
                if (shortfall <= 0) break;
                if (!usedIds.contains(q.getId())) {
                    selected.add(q);
                    usedIds.add(q.getId());
                    shortfall--;
                }
            }
        }

        Collections.shuffle(selected, new Random());
        return selected;
    }

    /**
     * 从桶中选取题目: 薄弱 deck 题优先, 每 deck 最多 quota/3; 剩余随机
     */
    private List<Quiz> pickFromBucket(List<Quiz> bucket, int quota,
                                      Set<Long> weakDeckIds, Set<Long> globalUsed) {
        if (quota <= 0 || bucket.isEmpty()) return List.of();

        List<Quiz> shuffled = new ArrayList<>(bucket);
        Collections.shuffle(shuffled, new Random());

        // 分薄弱和普通两组
        List<Quiz> weakQuizzes = new ArrayList<>();
        List<Quiz> normalQuizzes = new ArrayList<>();
        for (Quiz q : shuffled) {
            if (globalUsed.contains(q.getId())) continue;
            if (q.getDeckId() != null && weakDeckIds.contains(q.getDeckId())) {
                weakQuizzes.add(q);
            } else {
                normalQuizzes.add(q);
            }
        }

        List<Quiz> result = new ArrayList<>();
        int perDeckMax = Math.max(1, quota / 3);
        Map<Long, Integer> deckCounts = new HashMap<>();
        int weakLimit = Math.min(quota / 2, weakQuizzes.size());

        // 薄弱优先
        int taken = 0;
        for (Quiz q : weakQuizzes) {
            if (taken >= weakLimit || taken >= quota) break;
            Long did = q.getDeckId();
            int dc = deckCounts.getOrDefault(did, 0);
            if (dc >= perDeckMax) continue;
            result.add(q);
            deckCounts.put(did, dc + 1);
            taken++;
        }

        // 普通题填充
        for (Quiz q : normalQuizzes) {
            if (taken >= quota) break;
            result.add(q);
            taken++;
        }

        // 若仍不足, 追加剩余薄弱题
        if (taken < quota) {
            for (Quiz q : weakQuizzes) {
                if (taken >= quota) break;
                if (result.contains(q)) continue;
                result.add(q);
                taken++;
            }
        }

        return result;
    }

    // ═══════ 内部: 薄弱 deck 识别 ═══════

    /** 用户薄弱 deck 缓存（M5: 避免每次组卷全量扫描 attempts），TTL 5 分钟 */
    private final ConcurrentHashMap<Long, WeakDeckCacheEntry> weakDeckCache = new ConcurrentHashMap<>();
    private static final long WEAK_CACHE_TTL_MS = 5 * 60 * 1000L;
    private record WeakDeckCacheEntry(Set<Long> weakDeckIds, long ts) {}

    /**
     * 统计用户在各 deck 的历史正确率, 返回正确率 < 80% 的 deckId 集合
     * 结果按 userId 缓存 5 分钟（薄弱判定在分钟级稳定）
     */
    private Set<Long> getWeakDeckIds(Long userId, List<Quiz> pool) {
        long now = System.currentTimeMillis();
        WeakDeckCacheEntry cached = weakDeckCache.get(userId);
        if (cached != null && now - cached.ts < WEAK_CACHE_TTL_MS) {
            return cached.weakDeckIds;
        }

        Map<Long, Long> quizDeckMap = new HashMap<>();
        for (Quiz q : pool) {
            if (q.getDeckId() != null) {
                quizDeckMap.put(q.getId(), q.getDeckId());
            }
        }
        if (quizDeckMap.isEmpty()) return Set.of();

        Set<Long> poolQuizIds = quizDeckMap.keySet();
        List<QuizAttempt> attempts = quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getUserId, userId)
                        .eq(QuizAttempt::getAttemptType, "QUIZ")); // 排除错题回顾

        // 按 deck 统计: [correct, total]
        Map<Long, int[]> deckStats = new HashMap<>();
        for (QuizAttempt a : attempts) {
            if (a.getAnswerDetails() == null) continue;
            try {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> details = objectMapper.readValue(a.getAnswerDetails(), List.class);
                for (Map<String, Object> d : details) {
                    Long qid = parseLong(d.get("quizId"));
                    if (qid == null || !poolQuizIds.contains(qid)) continue;
                    Long deckId = quizDeckMap.get(qid);
                    if (deckId == null) continue;
                    boolean correct = parseBoolean(d.get("correct"));
                    deckStats.computeIfAbsent(deckId, k -> new int[2]);
                    deckStats.get(deckId)[1]++; // total
                    if (correct) deckStats.get(deckId)[0]++; // correct
                }
            } catch (Exception e) {
                log.debug("解析 answer_details 跳过: attemptId={}", a.getId());
            }
        }

        Set<Long> weak = new HashSet<>();
        for (Map.Entry<Long, int[]> e : deckStats.entrySet()) {
            int[] s = e.getValue();
            if (s[1] >= 2) { // 至少 2 次作答才有统计意义
                double rate = s[0] * 100.0 / s[1];
                if (rate < 80) weak.add(e.getKey());
            }
        }
        weakDeckCache.put(userId, new WeakDeckCacheEntry(weak, now));
        return weak;
    }

    // ═══════ 内部: 判分 ═══════

    private boolean scoreOne(Quiz quiz, String selected) {
        if (selected == null) return false;
        String quizType = quiz.getQuizType() != null ? quiz.getQuizType() : "";
        String answer = quiz.getAnswer() != null ? quiz.getAnswer() : "";

        return switch (quizType) {
            case "MULTI" -> {
                // 逗号分隔排序后集合相等
                Set<String> selSet = Arrays.stream(selected.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty())
                        .collect(Collectors.toSet());
                Set<String> ansSet = Arrays.stream(answer.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty())
                        .collect(Collectors.toSet());
                yield selSet.equals(ansSet);
            }
            case "FILL_BLANK" -> normalizeForCompare(selected).equals(normalizeForCompare(answer));
            default -> // SINGLE, JUDGE 等
                selected.trim().equalsIgnoreCase(answer.trim());
        };
    }

    /** 填空判分归一化: 去空白 + 忽略大小写 + 去中英文标点 */
    private String normalizeForCompare(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase()
                .replaceAll("[\\p{P}\\p{S}\\s]", "");
    }

    // ═══════ 内部: 报告生成 ═══════

    private Map<String, Object> buildReport(List<Quiz> quizzes,
                                            List<SubmitExamRequest.ExamAnswerDto> answers,
                                            Map<Long, Boolean> correctMap,
                                            int totalCorrect, int total) {
        // 题型标签
        Map<String, String> typeLabels = Map.of(
                "SINGLE", "单选", "MULTI", "多选", "JUDGE", "判断", "FILL_BLANK", "填空");

        // answerMap: quizId → selected
        Map<Long, String> answerMap = new HashMap<>();
        if (answers != null) {
            for (SubmitExamRequest.ExamAnswerDto a : answers) {
                answerMap.put(a.getQuizId(), a.getSelected());
            }
        }

        // 1. typeBreakdown
        Map<String, List<Quiz>> byType = quizzes.stream()
                .collect(Collectors.groupingBy(q -> q.getQuizType() != null ? q.getQuizType() : "UNKNOWN"));
        List<Map<String, Object>> typeList = new ArrayList<>();
        for (Map.Entry<String, List<Quiz>> e : byType.entrySet()) {
            String type = e.getKey();
            List<Quiz> qs = e.getValue();
            int ct = (int) qs.stream().filter(q -> correctMap.getOrDefault(q.getId(), false)).count();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", type);
            item.put("label", typeLabels.getOrDefault(type, type));
            item.put("correct", ct);
            item.put("total", qs.size());
            item.put("rate", round1(qs.isEmpty() ? 0 : ct * 100.0 / qs.size()));
            typeList.add(item);
        }
        typeList.sort(Comparator.comparing(a -> (String) a.get("type")));

        // 2. deckBreakdown
        Map<Long, List<Quiz>> byDeck = quizzes.stream()
                .filter(q -> q.getDeckId() != null)
                .collect(Collectors.groupingBy(Quiz::getDeckId));
        // 批量查 deck 标题（修复 N+1）
        Map<Long, CardDeck> deckMap = new HashMap<>();
        if (!byDeck.isEmpty()) {
            for (CardDeck d : cardDeckMapper.selectBatchIds(new ArrayList<>(byDeck.keySet()))) {
                deckMap.put(d.getId(), d);
            }
        }
        List<Map<String, Object>> deckList = new ArrayList<>();
        for (Map.Entry<Long, List<Quiz>> e : byDeck.entrySet()) {
            Long deckId = e.getKey();
            List<Quiz> qs = e.getValue();
            int ct = (int) qs.stream().filter(q -> correctMap.getOrDefault(q.getId(), false)).count();
            CardDeck deck = deckMap.get(deckId);
            String deckTitle = deck != null ? deck.getTitle() : "未知知识点";
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("deckId", deckId);
            item.put("deckTitle", deckTitle);
            item.put("correct", ct);
            item.put("total", qs.size());
            item.put("rate", round1(qs.isEmpty() ? 0 : ct * 100.0 / qs.size()));
            deckList.add(item);
        }
        deckList.sort((a, b) -> Double.compare((double) a.get("rate"), (double) b.get("rate")));

        // 3. weakQuizzes
        List<Map<String, Object>> weakList = new ArrayList<>();
        for (Quiz q : quizzes) {
            if (!correctMap.getOrDefault(q.getId(), true)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("quizId", q.getId());
                item.put("question", q.getQuestion());
                item.put("correctAnswer", q.getAnswer());
                item.put("yourAnswer", answerMap.getOrDefault(q.getId(), ""));
                item.put("explanation", q.getExplanation());
                weakList.add(item);
            }
        }

        // 4. suggestions (最多 5 条)
        List<String> suggestions = new ArrayList<>();
        for (Map<String, Object> tb : typeList) {
            double rate = (double) tb.get("rate");
            if (rate < 60) {
                suggestions.add(String.format("「%s」正确率偏低(%.1f%%), 建议专项练习", tb.get("label"), rate));
            }
        }
        for (Map<String, Object> db : deckList) {
            double rate = (double) db.get("rate");
            if (rate < 60) {
                suggestions.add(String.format("「%s」掌握度偏低(%.1f%%), 建议重做该组错题", db.get("deckTitle"), rate));
            }
        }
        double score = round1(totalCorrect * 100.0 / total);
        if (score >= 85) {
            suggestions.add("表现优秀, 可挑战更高难度");
        }
        if (suggestions.isEmpty()) {
            suggestions.add("整体表现良好, 保持复习节奏");
        }
        if (suggestions.size() > 5) {
            suggestions = suggestions.subList(0, 5);
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("typeBreakdown", typeList);
        report.put("deckBreakdown", deckList);
        report.put("weakQuizzes", weakList);
        report.put("suggestions", suggestions);
        return report;
    }

    // ═══════ 内部: 响应构建 ═══════

    private ExamSessionResponse buildResponse(ExamSession session, List<Quiz> quizzes,
                                              List<Map<String, Object>> answers,
                                              boolean includeAnswer) {
        ExamSessionResponse.ExamSessionResponseBuilder builder = ExamSessionResponse.builder()
                .id(session.getId())
                .title(session.getTitle())
                .examTrack(session.getExamTrack())
                .totalQuestions(session.getTotalQuestions())
                .timeLimitMinutes(session.getTimeLimitMinutes())
                .scorePercent(session.getScorePercent())
                .status(session.getStatus())
                .submittedAt(session.getSubmittedAt())
                .createdAt(session.getCreatedAt());

        if (quizzes != null) {
            builder.quizzes(quizzes.stream().map(q -> quizToMap(q, includeAnswer)).toList());
        }
        if (answers != null) {
            builder.answers(answers);
        }
        return builder.build();
    }

    /** Quiz → 前端响应 Map, options 解析为数组；考试阶段 includeAnswer=false 剥离答案与解析 */
    private Map<String, Object> quizToMap(Quiz q, boolean includeAnswer) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", q.getId());
        map.put("question", q.getQuestion());
        try {
            map.put("options", objectMapper.readValue(q.getOptions(), List.class));
        } catch (Exception e) {
            map.put("options", q.getOptions());
        }
        if (includeAnswer) {
            map.put("answer", q.getAnswer());
            map.put("explanation", q.getExplanation());
        }
        map.put("quizType", q.getQuizType());
        map.put("difficulty", q.getDifficulty());
        return map;
    }

    /** 解析组卷快照 JSON（保留组卷顺序并去重），为空/损坏时返回空列表（老数据退化） */
    private List<Long> parseSnapshot(String quizIdsJson) {
        if (quizIdsJson == null || quizIdsJson.isBlank()) return List.of();
        List<Long> ids = fromJson(quizIdsJson, new TypeReference<List<Long>>() {});
        if (ids == null) return List.of();
        return ids.stream().distinct().toList();
    }

    // ═══════ 内部: 归属校验 ═══════

    private ExamSession getAndVerify(Long sessionId, Long userId) {
        ExamSession session = examSessionMapper.selectById(sessionId);
        if (session == null) {
            throw new IllegalArgumentException("模考会话不存在: " + sessionId);
        }
        if (!session.getUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此模考");
        }
        return session;
    }

    // ═══════ 内部: JSON 工具 ═══════

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            log.error("JSON 序列化失败", e);
            return null;
        }
    }

    private <T> T fromJson(String json, TypeReference<T> typeRef) {
        try {
            return objectMapper.readValue(json, typeRef);
        } catch (Exception e) {
            log.warn("JSON 反序列化失败: {}", e.getMessage());
            return null;
        }
    }

    // ═══════ 内部: 数字工具 ═══════

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static Long parseLong(Object obj) {
        if (obj instanceof Number n) return n.longValue();
        if (obj instanceof String s) {
            try { return Long.parseLong(s); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    private static boolean parseBoolean(Object obj) {
        if (obj instanceof Boolean b) return b;
        return "true".equals(String.valueOf(obj));
    }
}
