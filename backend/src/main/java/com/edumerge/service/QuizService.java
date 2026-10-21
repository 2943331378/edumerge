package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.ai.AiQuizGenerator;
import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Document;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.CardDeckMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.MasteredQuizMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.entity.MasteredQuiz;
import com.edumerge.entity.SectionCoverage;
import com.edumerge.common.util.TitleUtils;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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
    private final SectionCoverageService sectionCoverageService;
    private final TransactionTemplate transactionTemplate;
    private final SectionAttributionService sectionAttributionService;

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
                       ObjectMapper objectMapper,
                       SectionCoverageService sectionCoverageService,
                       TransactionTemplate transactionTemplate,
                       SectionAttributionService sectionAttributionService) {
        this.sectionAttributionService = sectionAttributionService;
        this.sectionCoverageService = sectionCoverageService;
        this.transactionTemplate = transactionTemplate;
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
            throw new PreconditionFailedException("docId/sessionId 和 docUuid 不能为空");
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
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public List<Quiz> generateForSubject(Long subjectId) {
        com.edumerge.entity.Subject subject = subjectService.verifyOwnership(subjectId);
        Long userId = SecurityUtils.getCurrentUserId();
        List<Document> docs = subjectService.listDocuments(subjectId).stream()
                .filter(d -> "COMPLETED".equals(d.getStatus()))
                .filter(d -> d.getDocumentId() != null && !d.getDocumentId().isBlank())
                .toList();
        if (docs.isEmpty()) {
            throw new PreconditionFailedException("该学科下暂无可用文档（需至少一份处理完成的文档）");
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

    // ═══════ 错题变式（B4） ═══════

    /** 单次变式最多种子题数 */
    public static final int VARIATION_MAX_SEEDS = 5;

    /** 变式计划：短读取阶段产物。之后的 LLM 调用阶段不持有任何 DB 事务。 */
    record VariationPlan(Long docId, Long userId, String sectionId, String sectionTitle,
                         Integer startChunk, Integer endChunk,
                         List<Quiz> seeds, List<String> existingQuestions) {}

    /**
     * 基于当前用户在本文档的真实错题生成同考点变式题（仅文档模式）。
     * <ol>
     *   <li>{@link #prepareVariation}：归属校验 + 错题本/已掌握/章节范围读取（无 LLM、无长事务）</li>
     *   <li>逐题调用 {@link AiQuizGenerator#generateVariant}（LLM，不持有事务）；重复题干确定性剔除</li>
     *   <li>{@link #persistVariants}：短事务内建 QUIZ 卡组（挂原题章节）并写题</li>
     * </ol>
     * 不写答题记录，不改变错题本与掌握状态；错题回顾统计不受影响。
     *
     * @param requestedIds 客户端指定的种子错题（null=自动选取；空列表=4xx）
     */
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public List<Quiz> generateVariations(Long docId, List<Long> requestedIds) {
        VariationPlan plan = prepareVariation(docId, requestedIds);

        Set<String> seenKeys = new HashSet<>();
        for (String q : plan.existingQuestions()) seenKeys.add(normalizeQuestionKey(q));
        for (Quiz seed : plan.seeds()) seenKeys.add(normalizeQuestionKey(seed.getQuestion()));

        List<Quiz> variants = new ArrayList<>();
        for (Quiz seed : plan.seeds()) {
            List<Quiz> produced;
            try {
                produced = aiQuizGenerator.generateVariant(plan.docId(), plan.userId(), seed,
                        plan.sectionTitle(), plan.startChunk(), plan.endChunk(), plan.existingQuestions());
            } catch (Exception e) {
                // 单题失败不拖垮整批（与学科扇出策略一致）
                log.warn("错题变式生成失败（跳过该题）: docId={}, quizId={}, err={}", docId, seed.getId(), e.getMessage());
                continue;
            }
            for (Quiz v : produced) {
                if (v.getQuestion() == null || v.getQuestion().isBlank()) continue;
                if (!seenKeys.add(normalizeQuestionKey(v.getQuestion()))) {
                    log.info("错题变式题干与已有题重复，已剔除: docId={}, quizId={}", docId, seed.getId());
                    continue;
                }
                variants.add(v);
            }
        }
        if (variants.isEmpty()) {
            throw new IllegalStateException("错题变式生成失败：模型未产出可用的新题");
        }
        return persistVariants(plan, variants);
    }

    /**
     * 短读取：归属 → 错题本（限定本文档自有题、排除已掌握）→ 种子选择 → 同章节约束 → 章节 chunk 范围。
     * 所有 4xx 校验在此完成，确保 LLM 调用前已拒绝非法请求。
     */
    VariationPlan prepareVariation(Long docId, List<Long> requestedIds) {
        documentService.verifyOwnership(docId); // 非本人文档 → 403
        Long userId = SecurityUtils.getCurrentUserId();
        Document doc = documentService.getById(docId);
        if (doc == null || doc.getDocumentId() == null || doc.getDocumentId().isBlank()) {
            throw new PreconditionFailedException("文档尚未处理完成，无法生成变式题");
        }

        // 错题本（已限定 QUIZ 类型）按错误次数排序；答题记录里的 quizId 客户端可伪造，故再限定 docId 归属
        List<Long> errorIds = getErrorBook(docId).stream()
                .map(m -> (Long) m.get("quizId")).toList();
        Map<Long, Quiz> byId = new HashMap<>();
        if (!errorIds.isEmpty()) {
            for (Quiz q : quizMapper.selectBatchIds(errorIds)) byId.put(q.getId(), q);
        }
        Map<Long, Quiz> errorQuizzes = new LinkedHashMap<>();
        for (Long id : errorIds) {
            Quiz q = byId.get(id);
            if (q != null && docId.equals(q.getDocId())) errorQuizzes.put(id, q);
        }
        Set<Long> mastered = new HashSet<>(listMasteredQuizIds(docId));

        List<Quiz> seeds;
        if (requestedIds == null) {
            // 自动：取错误次数最多的未掌握题，并限定在同一章节
            List<Quiz> pool = errorQuizzes.values().stream()
                    .filter(q -> !mastered.contains(q.getId())).toList();
            if (pool.isEmpty()) {
                throw new PreconditionFailedException("本文档暂无未掌握的错题，无需生成变式题");
            }
            String section = pool.get(0).getSectionId();
            seeds = pool.stream()
                    .filter(q -> Objects.equals(q.getSectionId(), section))
                    .limit(VARIATION_MAX_SEEDS).toList();
        } else {
            if (requestedIds.isEmpty()) throw new PreconditionFailedException("请至少选择 1 道错题");
            Set<Long> distinct = new LinkedHashSet<>();
            for (Long id : requestedIds) {
                if (id == null || id <= 0) throw new PreconditionFailedException("错题 ID 非法");
                distinct.add(id);
            }
            if (distinct.size() > VARIATION_MAX_SEEDS) {
                throw new PreconditionFailedException("单次最多选择 " + VARIATION_MAX_SEEDS + " 道错题");
            }
            List<Quiz> chosen = new ArrayList<>();
            for (Long id : distinct) {
                Quiz q = errorQuizzes.get(id);
                if (q == null) throw new PreconditionFailedException("所选题目不在本文档错题本中: " + id);
                if (!mastered.contains(id)) chosen.add(q);
            }
            if (chosen.isEmpty()) throw new PreconditionFailedException("所选错题均已掌握，无需生成变式题");
            seeds = chosen;
        }

        // 同章节约束：一次变式只落到一个章节卡组（null 视为一个独立分组）
        if (seeds.stream().map(Quiz::getSectionId).distinct().count() > 1) {
            throw new PreconditionFailedException("一次变式请选择同一章节的错题");
        }

        String sectionId = seeds.get(0).getSectionId();
        if (sectionId != null && sectionId.isBlank()) sectionId = null;
        String sectionTitle = null;
        Integer startChunk = null;
        Integer endChunk = null;
        if (sectionId != null) {
            // 章节 chunk 范围只来自 section_coverage（本文档 + 该章节）；缺失则不给范围，不做跨章检索
            SectionCoverage cov = sectionCoverageService.getByDocAndSection(docId, sectionId);
            if (cov != null) {
                sectionTitle = cov.getSectionTitle();
                Integer s = cov.getStartChunk();
                Integer e = cov.getEndChunk();
                if (s != null && e != null && s >= 0 && e >= s) {
                    startChunk = s;
                    endChunk = e;
                }
            }
        }

        if (sectionId != null && (startChunk == null || endChunk == null)) {
            SectionAttributionService.SectionScope scope = sectionAttributionService.findScope(docId, sectionId);
            if (scope != null) {
                sectionTitle = scope.title();
                startChunk = scope.startChunk();
                endChunk = scope.endChunk();
            }
        }
        return new VariationPlan(docId, userId, sectionId, sectionTitle, startChunk, endChunk,
                seeds, listExistingQuestions(docId));
    }

    /** 短事务落库：QUIZ 卡组挂原题章节，题目与卡组 sectionId 同步 */
    private List<Quiz> persistVariants(VariationPlan plan, List<Quiz> variants) {
        String base = plan.sectionTitle() != null && !plan.sectionTitle().isBlank() ? plan.sectionTitle() : "错题";
        String title = base + " · 变式题 " + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"));
        return transactionTemplate.execute(status -> {
            CardDeck deck = CardDeck.builder()
                    .docId(plan.docId())
                    .title(TitleUtils.sanitize(title, TitleUtils.DB_TITLE_MAX))
                    .type("QUIZ")
                    .sectionId(plan.sectionId())
                    .createdAt(LocalDateTime.now())
                    .build();
            cardDeckMapper.insert(deck);
            for (Quiz v : variants) {
                v.setDeckId(deck.getId());
                v.setSectionId(plan.sectionId());
            }
            quizMapper.insert(variants, 50);
            log.info("错题变式写入完成: docId={}, deckId={}, 题数={}", plan.docId(), deck.getId(), variants.size());
            return variants;
        });
    }

    /** 题干去重键：忽略空白与大小写（仅确定性的完全相同题干判定） */
    static String normalizeQuestionKey(String question) {
        return question == null ? "" : question.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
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

    /**
     * 当前用户未掌握的错题（仅正式 QUIZ 作答、仅自有题目、未删除），按错误次数降序后截断。
     * 截断发生在全部过滤之后，调用方不得从已截断的 dashboard 结果中再过滤。
     *
     * @param docId 可选；非 null 时只保留题目真实归属该文档的错题（subject 级作答的 attempt.docId 为 null，按题目 docId 过滤）
     * @param limit 返回上限，服务端钳制到 [1, 50]
     * @return 每项含 quizId, question, docId, errorCount 等（与 getErrorBook 同结构）
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listUnmasteredErrors(Long docId, int limit) {
        Long userId = SecurityUtils.getCurrentUserId();
        Set<Long> masteredIds = masteredQuizMapper.selectList(
                        new LambdaQueryWrapper<MasteredQuiz>()
                                .eq(MasteredQuiz::getUserId, userId)
                                .select(MasteredQuiz::getQuizId))
                .stream().map(MasteredQuiz::getQuizId).collect(Collectors.toSet());
        int cap = Math.min(Math.max(limit, 1), 50);
        return buildErrorBook(listQuizAttemptsForErrors()).stream()
                .filter(m -> m.get("docId") != null)
                .filter(m -> docId == null || docId.equals(m.get("docId")))
                .filter(m -> !masteredIds.contains((Long) m.get("quizId")))
                .limit(cap)
                .toList();
    }

    /** 错题聚合只需要 id 与 answer_details，避免加载整行 */
    private List<QuizAttempt> listQuizAttemptsForErrors() {
        Long userId = SecurityUtils.getCurrentUserId();
        return quizAttemptMapper.selectList(
                new LambdaQueryWrapper<QuizAttempt>()
                        .select(QuizAttempt::getId, QuizAttempt::getAnswerDetails)
                        .eq(QuizAttempt::getUserId, userId)
                        .eq(QuizAttempt::getAttemptType, "QUIZ"));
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
        Long userId = SecurityUtils.getCurrentUserId();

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
            // 只允许本人题目进入错题本：answer_details 中的 quizId 可被伪造，不能信任
            if (quiz == null || !Objects.equals(quiz.getUserId(), userId)) continue;
            if (quiz.getDeleted() != null && quiz.getDeleted() != 0) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("quizId", quiz.getId());
            item.put("docId", quiz.getDocId());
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
