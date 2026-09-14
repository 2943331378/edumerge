package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.ai.AiQuizGenerator;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Document;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.CardDeckMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.MasteredQuizMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.entity.MasteredQuiz;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 测试题业务服务 — CRUD + AI 生成 + 答题统计
 */
@Slf4j
@Service
public class QuizService {

    private final QuizMapper quizMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final MasteredQuizMapper masteredQuizMapper;
    private final CardDeckMapper cardDeckMapper;
    private final CardDeckService cardDeckService;
    private final AiQuizGenerator aiQuizGenerator;
    private final SessionService sessionService;
    private final DocumentService documentService;
    private final StatsService statsService;
    private final LearnerMemoryService learnerMemoryService;
    private final SubjectService subjectService;
    private final ObjectMapper objectMapper;

    @Autowired
    public QuizService(QuizMapper quizMapper,
                       QuizAttemptMapper quizAttemptMapper,
                       MasteredQuizMapper masteredQuizMapper,
                       CardDeckMapper cardDeckMapper,
                       CardDeckService cardDeckService,
                       AiQuizGenerator aiQuizGenerator,
                       SessionService sessionService,
                       DocumentService documentService,
                       StatsService statsService,
                       LearnerMemoryService learnerMemoryService,
                       SubjectService subjectService,
                       ObjectMapper objectMapper) {
        this.quizMapper = quizMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.masteredQuizMapper = masteredQuizMapper;
        this.cardDeckMapper = cardDeckMapper;
        this.cardDeckService = cardDeckService;
        this.aiQuizGenerator = aiQuizGenerator;
        this.sessionService = sessionService;
        this.documentService = documentService;
        this.statsService = statsService;
        this.learnerMemoryService = learnerMemoryService;
        this.subjectService = subjectService;
        this.objectMapper = objectMapper;
    }

    // ═══════ CRUD ═══════

    @Transactional(readOnly = true)
    public List<Quiz> listByDocId(Long docId) {
        return quizMapper.selectList(
                new LambdaQueryWrapper<Quiz>()
                        .eq(Quiz::getDocId, docId)
                        .orderByAsc(Quiz::getId)
                        .last("LIMIT 500"));
    }

    @Transactional(readOnly = true)
    public List<Quiz> listByDocIdAndType(Long docId, String quizType) {
        return quizMapper.selectList(
                new LambdaQueryWrapper<Quiz>()
                        .eq(Quiz::getDocId, docId)
                        .eq(Quiz::getQuizType, quizType)
                        .orderByAsc(Quiz::getId));
    }

    @Transactional
    public Quiz create(Quiz quiz) {
        quizMapper.insert(quiz);
        log.info("测试题已创建: id={}, docId={}", quiz.getId(), quiz.getDocId());
        return quiz;
    }

    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public void batchCreate(List<Quiz> quizzes) {
        quizMapper.insert(quizzes, 50);
        log.info("批量创建测试题完成: 数量={}", quizzes.size());
    }

    @Transactional(readOnly = true)
    public List<Quiz> listByDeckId(Long deckId) {
        return quizMapper.selectList(
                new LambdaQueryWrapper<Quiz>()
                        .eq(Quiz::getDeckId, deckId)
                        .orderByAsc(Quiz::getId));
    }

    /** 仅查询题干，供 AI 生成去重（M3: 避免 LIMIT 500 导致去重失效） */
    @Transactional(readOnly = true)
    public List<String> listExistingQuestions(Long docId) {
        return quizMapper.selectList(
                        new LambdaQueryWrapper<Quiz>()
                                .eq(Quiz::getDocId, docId)
                                .select(Quiz::getQuestion)
                                .last("LIMIT 2000"))
                .stream()
                .map(Quiz::getQuestion)
                .toList();
    }

    @Transactional
    public void updateById(Quiz quiz) {
        verifyOwnership(quiz.getId());
        quizMapper.updateById(quiz);
        log.info("测试题已更新: id={}", quiz.getId());
    }

    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public int deleteById(Long id) {
        verifyOwnership(id);
        int rows = quizMapper.deleteById(id);
        if (rows > 0) log.info("测试题已删除: id={}", id);
        return rows;
    }

    /**
     * 题目存疑上报 — 标记为 NEEDS_REVIEW 并记录原因
     */
    @Transactional
    public void reportQuizIssue(Long quizId, String reason) {
        verifyOwnership(quizId);
        Quiz quiz = new Quiz();
        quiz.setId(quizId);
        quiz.setVerifyStatus("NEEDS_REVIEW");
        quiz.setVerifyReason(reason);
        quiz.setVerifiedAt(LocalDateTime.now());
        quizMapper.updateById(quiz);
        log.info("题目存疑上报: id={}, reason={}", quizId, reason);
    }

    /**
     * 更新题目核验状态（已核实/确认有误/取消存疑）
     */
    @Transactional
    public void setVerifyStatus(Long quizId, String status, String note) {
        verifyOwnership(quizId);
        Quiz quiz = new Quiz();
        quiz.setId(quizId);
        quiz.setVerifyStatus(status);
        if (note != null && !note.isBlank()) quiz.setVerifyReason(note);
        quiz.setVerifiedAt(LocalDateTime.now());
        quizMapper.updateById(quiz);
        log.info("题目核验状态更新: id={}, status={}", quizId, status);
    }

    private void verifyOwnership(Long quizId) {
        Quiz quiz = getById(quizId);
        if (quiz == null) throw new IllegalArgumentException("题目不存在: " + quizId);
        Long userId = SecurityUtils.getCurrentUserId();
        Document doc = documentService.getById(quiz.getDocId());
        if (doc == null || !doc.getUserId().equals(userId)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权操作此题目");
        }
    }

    @Transactional(readOnly = true)
    public Quiz getById(Long id) {
        return quizMapper.selectById(id);
    }

    /** sessionId → docId 委托 */
    public Long resolveDocId(Long sessionId) {
        return sessionService.resolveDocId(sessionId);
    }

    // ═══════ AI 生成 ═══════

    /**
     * 生成测试题（支持 sessionId 或 docId+docUuid 两种入参）
     *
     * @return 生成的测试题列表
     * @throws IllegalArgumentException 参数校验失败
     */
    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public List<Quiz> generate(String docIdStr, String docUuid, String sessionIdStr, String sectionContext, Integer startChunk, Integer endChunk) {
        // sessionId 优先: 解析为 docId + docUuid
        if (sessionIdStr != null && !sessionIdStr.isBlank()) {
            try {
                Long sid = Long.parseLong(sessionIdStr);
                docIdStr = String.valueOf(sessionService.resolveDocId(sid));
                docUuid = sessionService.resolveDocUuid(sid);
            } catch (Exception e) {
                throw new IllegalArgumentException("会话无效: " + e.getMessage());
            }
        }

        if (docIdStr == null || docUuid == null) {
            throw new IllegalArgumentException("docId/sessionId 和 docUuid 不能为空");
        }

        Long docId = Long.parseLong(docIdStr);
        Long userId = SecurityUtils.getCurrentUserId();

        // 加载已有题目，传问题列表给 AI 以避免重复（M3: 专用去重查询，避免 LIMIT 500 截断）
        List<String> existingQuestions = listExistingQuestions(docId);

        List<Quiz> quizzes = aiQuizGenerator.generate(docId, userId, docUuid, existingQuestions, sectionContext, startChunk, endChunk);
        if (quizzes.isEmpty()) {
            throw new IllegalStateException("未检索到文档内容，生成失败");
        }
        return quizzes;
    }

    /**
     * 学科级生成：创建一个跨文档学科卡组，逐文档扇出生成写入同一卡组。
     * 题目保留各自真实 docId（可追溯），卡组挂 subjectId（混合出题/统计聚合）。
     */
    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public List<Quiz> generateForSubject(Long subjectId) {
        com.edumerge.entity.Subject subject = subjectService.verifyOwnership(subjectId);
        Long userId = SecurityUtils.getCurrentUserId();
        List<Document> docs = subjectService.listDocuments(subjectId).stream()
                .filter(d -> "COMPLETED".equals(d.getStatus()))
                .filter(d -> d.getDocumentId() != null && !d.getDocumentId().isBlank())
                .toList();
        if (docs.isEmpty()) {
            throw new IllegalStateException("该学科下暂无可用文档（需至少一份处理完成的文档）");
        }

        String deckTitle = subject.getName() + " 综合测验 "
                + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"));
        Long deckId = cardDeckService.createForSubject(subjectId, "QUIZ", deckTitle).getId();

        // 去重：同学科历史卡组的所有题目（跨文档）
        List<String> existingQuestions = new ArrayList<>(listExistingQuestionsForSubject(subjectId));
        List<Quiz> all = new ArrayList<>();
        for (Document doc : docs) {
            try {
                List<Quiz> part = aiQuizGenerator.generateIntoDeck(
                        doc.getId(), userId, doc.getDocumentId(), existingQuestions, deckId);
                part.forEach(q -> existingQuestions.add(q.getQuestion()));
                all.addAll(part);
            } catch (Exception e) {
                log.warn("学科扇出生成失败（跳过该文档）: subjectId={}, docId={}, err={}", subjectId, doc.getId(), e.getMessage());
            }
        }
        if (all.isEmpty()) {
            cardDeckService.delete(deckId);
            throw new IllegalStateException("未检索到文档内容，生成失败");
        }
        log.info("学科级测验生成完成: subjectId={}, deckId={}, 文档数={}, 题数={}", subjectId, deckId, docs.size(), all.size());
        return all;
    }

    /** 同学科全部历史卡组的题目（跨文档去重用） */
    @Transactional(readOnly = true)
    public List<String> listExistingQuestionsForSubject(Long subjectId) {
        List<CardDeck> decks = cardDeckMapper.selectList(
                new LambdaQueryWrapper<CardDeck>()
                        .eq(CardDeck::getSubjectId, subjectId)
                        .eq(CardDeck::getType, "QUIZ"));
        if (decks.isEmpty()) return List.of();
        List<Long> deckIds = decks.stream().map(CardDeck::getId).toList();
        return quizMapper.selectList(new LambdaQueryWrapper<Quiz>()
                        .in(Quiz::getDeckId, deckIds)
                        .orderByAsc(Quiz::getId)
                        .last("LIMIT 200"))
                .stream().map(Quiz::getQuestion).filter(Objects::nonNull).toList();
    }

    // ═══════ 答题记录 ═══════

    /** 保存答题记录 — 服务端按 answerDetails 重新判分，不信任客户端提交的成绩 */
    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "learningStats"}, key = "T(com.edumerge.security.SecurityUtils).getCurrentUserId()")
    public QuizAttempt saveAttempt(QuizAttempt attempt) {
        Long userId = SecurityUtils.getCurrentUserId();
        attempt.setUserId(userId);

        // attemptType 默认正式测验（QUIZ），错题回顾为 REVIEW
        if (attempt.getAttemptType() == null || attempt.getAttemptType().isBlank()) {
            attempt.setAttemptType("QUIZ");
        }

        // deckId 归属校验: 单文档卡组 deck 必须属于该 docId；学科级卡组校验学科归属并回填 subjectId
        if (attempt.getDeckId() != null) {
            CardDeck deck = cardDeckMapper.selectById(attempt.getDeckId());
            if (deck == null) {
                throw new IllegalArgumentException("卡片组不存在: " + attempt.getDeckId());
            }
            if (deck.getSubjectId() != null) {
                subjectService.verifyOwnership(deck.getSubjectId());
                attempt.setSubjectId(deck.getSubjectId());
                attempt.setDocId(null); // 学科级答题不归属单一文档
            } else if (attempt.getDocId() != null) {
                if (deck.getDocId() == null || !deck.getDocId().equals(attempt.getDocId())) {
                    throw new IllegalArgumentException("卡片组与文档不匹配");
                }
            } else {
                throw new IllegalArgumentException("docId 不能为空");
            }
        }

        // 服务端重判分（修复成绩可伪造、统计被污染问题）
        if (attempt.getAnswerDetails() != null && !attempt.getAnswerDetails().isBlank()) {
            rescore(attempt);
        } else {
            attempt.setTotalQuestions(0);
            attempt.setCorrectCount(0);
            attempt.setScorePercent(0d);
        }

        quizAttemptMapper.insert(attempt);
        statsService.clearRecapCache(attempt.getUserId());
        log.info("测验记录已保存: id={}, docId={}, type={}, score={}%", attempt.getId(), attempt.getDocId(), attempt.getAttemptType(), attempt.getScorePercent());
        // Phase 3: 错题写入 learner_memory（仅正式测验，REVIEW 不污染学习者记忆；学科级答题同样写入）
        if ("QUIZ".equals(attempt.getAttemptType())
                && (attempt.getDocId() != null || attempt.getSubjectId() != null)
                && attempt.getScorePercent() != null && attempt.getScorePercent() < 80) {
            try {
                learnerMemoryService.onQuizAttempt(attempt);
            } catch (Exception e) {
                log.warn("记忆写入失败 (quiz attempt): {}", e.getMessage());
            }
        }
        return attempt;
    }

    /** 按数据库中的正确答案重新判分并覆盖客户端成绩（与模考 scoreOne 规则一致） */
    private void rescore(QuizAttempt attempt) {
        List<Map<String, Object>> details;
        try {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> parsed = objectMapper.readValue(attempt.getAnswerDetails(), List.class);
            details = parsed != null ? parsed : new ArrayList<>();
        } catch (Exception e) {
            log.warn("answerDetails 解析失败, 按空作答处理: {}", e.getMessage());
            details = new ArrayList<>();
        }

        // 批量查题，避免 N+1
        Set<Long> ids = new LinkedHashSet<>();
        for (Map<String, Object> d : details) {
            Long qid = parseQuizIdQuietly(d.get("quizId"));
            if (qid != null) ids.add(qid);
        }
        Map<Long, Quiz> quizMap = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Quiz q : quizMapper.selectBatchIds(new ArrayList<>(ids))) {
                quizMap.put(q.getId(), q);
            }
        }

        int total = 0;
        int correct = 0;
        for (Map<String, Object> d : details) {
            Long qid = parseQuizIdQuietly(d.get("quizId"));
            Object sel = d.get("selectedAnswer");
            if (sel == null) sel = d.get("selected"); // 兼容字段名
            String selected = sel != null ? String.valueOf(sel) : "";
            Quiz quiz = qid != null ? quizMap.get(qid) : null;
            boolean ok = quiz != null && scoreOne(quiz, selected);
            d.put("correct", ok); // 覆盖客户端判分
            total++;
            if (ok) correct++;
        }

        attempt.setTotalQuestions(total);
        attempt.setCorrectCount(correct);
        attempt.setScorePercent(total > 0 ? Math.round(correct * 100.0 / total * 10.0) / 10.0 : 0d);
        try {
            attempt.setAnswerDetails(objectMapper.writeValueAsString(details));
        } catch (Exception e) {
            log.warn("answerDetails 回写失败: {}", e.getMessage());
        }
    }

    /** 判分规则 — 与 ExamSimulatorService.scoreOne 保持一致（填空删空白+标点，多选集合相等，其余 trim+忽略大小写） */
    private boolean scoreOne(Quiz quiz, String selected) {
        if (selected == null) return false;
        String quizType = quiz.getQuizType() != null ? quiz.getQuizType() : "";
        String answer = quiz.getAnswer() != null ? quiz.getAnswer() : "";
        return switch (quizType) {
            case "MULTI" -> {
                Set<String> selSet = Arrays.stream(selected.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty())
                        .collect(Collectors.toSet());
                Set<String> ansSet = Arrays.stream(answer.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty())
                        .collect(Collectors.toSet());
                yield selSet.equals(ansSet);
            }
            case "FILL_BLANK" -> normalizeForCompare(selected).equals(normalizeForCompare(answer));
            default -> selected.trim().equalsIgnoreCase(answer.trim());
        };
    }

    /** 填空判分归一化: 去空白 + 忽略大小写 + 去中英文标点 */
    private String normalizeForCompare(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase()
                .replaceAll("[\\p{P}\\p{S}\\s]", "");
    }

    private Long parseQuizIdQuietly(Object obj) {
        if (obj instanceof Number n) return n.longValue();
        if (obj instanceof String s) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    /** 查询某文档的答题历史（仅当前用户，limit 上限保护） */
    @Transactional(readOnly = true)
    public List<QuizAttempt> listAttempts(Long docId, int limit) {
        Long userId = SecurityUtils.getCurrentUserId();
        return quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getDocId, docId)
                        .eq(QuizAttempt::getUserId, userId)
                        .orderByDesc(QuizAttempt::getCreatedAt)
                        .last("LIMIT " + Math.min(Math.max(limit, 1), 100)));
    }

    /** 学科级答题历史（subject_id 维度，沿用 attemptType 过滤约定在调用方处理） */
    @Transactional(readOnly = true)
    public List<QuizAttempt> listAttemptsBySubject(Long subjectId, int limit) {
        subjectService.verifyOwnership(subjectId);
        Long userId = SecurityUtils.getCurrentUserId();
        return quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getSubjectId, subjectId)
                        .eq(QuizAttempt::getUserId, userId)
                        .orderByDesc(QuizAttempt::getCreatedAt)
                        .last("LIMIT " + Math.min(Math.max(limit, 1), 100)));
    }

    // ═══════ 错题本 & 薄弱度 ═══════

    /**
     * 全局错题本: 聚合所有答题记录中的错误题目
     *
     * @return 每项含 quizId, question, options, answer, explanation, errorCount, deckId
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getErrorBook(Long docId) {
        return buildErrorBook(listQuizAttemptsByDoc(docId));
    }

    /** 学科级错题本：同学科全部答题记录聚合（沿用 attemptType='QUIZ' 过滤约定） */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getErrorBookBySubject(Long subjectId) {
        subjectService.verifyOwnership(subjectId);
        return buildErrorBook(listQuizAttemptsBySubject(subjectId));
    }

    private List<QuizAttempt> listQuizAttemptsByDoc(Long docId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getDocId, docId)
                        .eq(QuizAttempt::getUserId, userId)
                        .eq(QuizAttempt::getAttemptType, "QUIZ") // 排除错题回顾，避免统计污染
                        .orderByDesc(QuizAttempt::getCreatedAt));
    }

    private List<QuizAttempt> listQuizAttemptsBySubject(Long subjectId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .eq(QuizAttempt::getSubjectId, subjectId)
                        .eq(QuizAttempt::getUserId, userId)
                        .eq(QuizAttempt::getAttemptType, "QUIZ")
                        .orderByDesc(QuizAttempt::getCreatedAt));
    }

    private List<Map<String, Object>> buildErrorBook(List<QuizAttempt> attempts) {

        // 统计每道题的错误次数
        Map<Long, int[]> errorMap = new LinkedHashMap<>();
        for (QuizAttempt a : attempts) {
            if (a.getAnswerDetails() == null) continue;
            try {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> details = objectMapper.readValue(a.getAnswerDetails(), List.class);
                for (Map<String, Object> d : details) {
                    boolean correct = parseCorrect(d.get("correct"));
                    if (!correct) {
                        Long quizId = parseQuizIdQuietly(d.get("quizId"));
                        errorMap.computeIfAbsent(quizId, k -> new int[]{0});
                        errorMap.get(quizId)[0]++;
                    }
                }
            } catch (Exception e) {
                log.warn("解析 answer_details 失败: attemptId={}", a.getId(), e);
            }
        }

        // 查询错题对应的 Quiz 实体（批量查询，修复 N+1）
        List<Long> errIds = errorMap.keySet().stream().filter(Objects::nonNull).toList();
        Map<Long, Quiz> quizMap = new HashMap<>();
        if (!errIds.isEmpty()) {
            for (Quiz q : quizMapper.selectBatchIds(errIds)) {
                quizMap.put(q.getId(), q);
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<Long, int[]> entry : errorMap.entrySet()) {
            Quiz quiz = quizMap.get(entry.getKey());
            if (quiz == null) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("quizId", quiz.getId());
            item.put("question", quiz.getQuestion());
            item.put("options", quiz.getOptions());
            item.put("answer", quiz.getAnswer());
            item.put("explanation", quiz.getExplanation());
            item.put("quizType", quiz.getQuizType());
            item.put("errorCount", entry.getValue()[0]);
            item.put("deckId", quiz.getDeckId());
            item.put("verifyStatus", quiz.getVerifyStatus());
            item.put("verifyReason", quiz.getVerifyReason());
            result.add(item);
        }

        result.sort((a, b) -> Integer.compare((int) b.get("errorCount"), (int) a.get("errorCount")));
        return result;
    }

    /**
     * 按知识点(deck)统计正确率 — 用于薄弱度热力图
     *
     * @return 每项含 deckId, totalQuestions, correctCount, accuracyRate
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getWeakness(Long docId) {
        return buildWeakness(listQuizAttemptsByDoc(docId));
    }

    /** 学科级薄弱度热力：同学科全部答题记录按 deck 聚合（沿用 attemptType='QUIZ' 过滤约定） */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getWeaknessBySubject(Long subjectId) {
        subjectService.verifyOwnership(subjectId);
        return buildWeakness(listQuizAttemptsBySubject(subjectId));
    }

    private List<Map<String, Object>> buildWeakness(List<QuizAttempt> attempts) {

        // 批量收集所有涉及的 quizId，建立 id→deckId 映射（批量查询，修复 N+1）
        Set<Long> allQuizIds = new LinkedHashSet<>();
        for (QuizAttempt a : attempts) {
            if (a.getAnswerDetails() == null) continue;
            try {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> details = objectMapper.readValue(a.getAnswerDetails(), List.class);
                for (Map<String, Object> d : details) {
                    Long qid = parseQuizIdQuietly(d.get("quizId"));
                    if (qid != null) allQuizIds.add(qid);
                }
            } catch (Exception e) {
                log.warn("解析 answer_details 失败: attemptId={}", a.getId(), e);
            }
        }

        Map<Long, Long> quizDeckMap = new LinkedHashMap<>();
        if (!allQuizIds.isEmpty()) {
            for (Quiz quiz : quizMapper.selectBatchIds(new ArrayList<>(allQuizIds))) {
                if (quiz.getDeckId() != null) {
                    quizDeckMap.put(quiz.getId(), quiz.getDeckId());
                }
            }
        }

        // 按 deckId 统计: [totalQuestions, correctCount]
        Map<Long, long[]> deckStats = new LinkedHashMap<>();
        for (QuizAttempt a : attempts) {
            if (a.getAnswerDetails() == null) continue;
            try {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> details = objectMapper.readValue(a.getAnswerDetails(), List.class);
                for (Map<String, Object> d : details) {
                    boolean correct = parseCorrect(d.get("correct"));
                    Long quizId = parseQuizIdQuietly(d.get("quizId"));
                    Long deckId = quizDeckMap.get(quizId);
                    if (deckId == null) continue;
                    deckStats.computeIfAbsent(deckId, k -> new long[]{0, 0});
                    deckStats.get(deckId)[0]++;
                    if (correct) deckStats.get(deckId)[1]++;
                }
            } catch (Exception e) {
                log.warn("解析 answer_details 失败: attemptId={}", a.getId(), e);
            }
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<Long, long[]> entry : deckStats.entrySet()) {
            long total = entry.getValue()[0];
            long correct = entry.getValue()[1];
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("deckId", entry.getKey());
            item.put("totalQuestions", total);
            item.put("correctCount", correct);
            item.put("accuracyRate", total > 0 ? Math.round(correct * 100.0 / total) : 0);
            result.add(item);
        }

        result.sort(Comparator.comparingLong(a -> (long) a.get("accuracyRate")));
        return result;
    }

    // ═══════ 错题掌握状态 ═══════

    public List<Long> listMasteredQuizIds(Long docId) {
        Long userId = SecurityUtils.getCurrentUserId();
        // Join quizzes to filter by docId
        List<Long> quizIds = quizMapper.selectList(
                new LambdaQueryWrapper<Quiz>().eq(Quiz::getDocId, docId).select(Quiz::getId)
        ).stream().map(Quiz::getId).toList();
        if (quizIds.isEmpty()) return List.of();
        return masteredQuizMapper.selectList(
                new LambdaQueryWrapper<MasteredQuiz>()
                        .eq(MasteredQuiz::getUserId, userId)
                        .in(MasteredQuiz::getQuizId, quizIds)
        ).stream().map(MasteredQuiz::getQuizId).toList();
    }

    public void markMastered(Long quizId) {
        verifyOwnership(quizId); // 修复越权: 任何登录用户可标记任意题目
        Long userId = SecurityUtils.getCurrentUserId();
        LambdaQueryWrapper<MasteredQuiz> wrapper = new LambdaQueryWrapper<MasteredQuiz>()
                .eq(MasteredQuiz::getUserId, userId)
                .eq(MasteredQuiz::getQuizId, quizId);
        if (masteredQuizMapper.selectCount(wrapper) == 0) {
            MasteredQuiz mq = MasteredQuiz.builder().userId(userId).quizId(quizId).build();
            masteredQuizMapper.insert(mq);
        }
    }

    public void unmarkMastered(Long quizId) {
        verifyOwnership(quizId); // 修复越权
        Long userId = SecurityUtils.getCurrentUserId();
        masteredQuizMapper.delete(
                new LambdaQueryWrapper<MasteredQuiz>()
                        .eq(MasteredQuiz::getUserId, userId)
                        .eq(MasteredQuiz::getQuizId, quizId)
        );
    }

    // ═══════ 内部工具 ═══════

    private boolean parseCorrect(Object correctObj) {
        if (correctObj instanceof Boolean b) return b;
        return "true".equals(String.valueOf(correctObj));
    }


}
