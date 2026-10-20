package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.dto.ChapterMasteryResponse;
import com.edumerge.dto.ChapterMasteryResponse.ChapterNode;
import com.edumerge.entity.Document;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.QuizAttemptMapper;
import com.edumerge.mapper.QuizMapper;
import com.edumerge.security.SecurityUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 章节掌握度聚合 — 纯数据库 + JSON 计算，不触发 AI，不做全库扫描。
 *
 * 数据来源：document_outlines（章节树）、quizzes/flashcards（sectionId 归属）、
 * quiz_attempts（QUIZ 正式测验的逐题作答）。所有查询均带 userId，防止越权读取。
 */
@Slf4j
@Service
public class ChapterMasteryService {

    /** 大纲最大解析深度（与 AiOutlineGenerator 的 4 级上限留余量） */
    static final int MAX_DEPTH = 8;
    /** 已掌握的正确率门槛 */
    static final double MASTERED_ACCURACY = 80.0;

    private final DocumentService documentService;
    private final DocumentOutlineService outlineService;
    private final QuizMapper quizMapper;
    private final QuizAttemptMapper quizAttemptMapper;
    private final FlashcardMapper flashcardMapper;
    private final ObjectMapper objectMapper;

    public ChapterMasteryService(DocumentService documentService,
                                 DocumentOutlineService outlineService,
                                 QuizMapper quizMapper,
                                 QuizAttemptMapper quizAttemptMapper,
                                 FlashcardMapper flashcardMapper,
                                 ObjectMapper objectMapper) {
        this.documentService = documentService;
        this.outlineService = outlineService;
        this.quizMapper = quizMapper;
        this.quizAttemptMapper = quizAttemptMapper;
        this.flashcardMapper = flashcardMapper;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public ChapterMasteryResponse calculate(Long docId) {
        // 先校验归属：非本人文档直接 403，不进入任何数据查询
        documentService.verifyOwnership(docId);
        Long userId = SecurityUtils.getCurrentUserId();
        LocalDateTime now = LocalDateTime.now();

        Document doc = documentService.getById(docId);
        String docName = "";
        if (doc != null) {
            docName = doc.getTitle() != null && !doc.getTitle().isBlank() ? doc.getTitle() : doc.getFileName();
        }

        // 1. 章节树
        DocumentOutline outline = outlineService.getByDocId(docId);
        Map<String, Node> byId = new HashMap<>();
        List<Node> roots = parseSections(outline == null ? null : outline.getOutlineJson(), byId);

        // 2. 题目（只取归属与作答判定所需列）
        List<Quiz> quizzes = quizMapper.selectList(new LambdaQueryWrapper<Quiz>()
                .select(Quiz::getId, Quiz::getSectionId, Quiz::getDeckId)
                .eq(Quiz::getDocId, docId)
                .eq(Quiz::getUserId, userId)
                .and(w -> w.isNull(Quiz::getStatus).or().ne(Quiz::getStatus, "ARCHIVED")));

        // 3. 每题最新一次 QUIZ 作答结果（REVIEW 错题回顾不计）
        Set<Long> deckIds = new HashSet<>();
        for (Quiz quiz : quizzes) if (quiz.getDeckId() != null) deckIds.add(quiz.getDeckId());
        Map<Long, Boolean> latestCorrect = latestAnswers(userId, docId, deckIds);

        long answeredQuestions = 0;
        long unmappedQuestions = 0;
        for (Quiz q : quizzes) {
            Boolean correct = latestCorrect.get(q.getId());
            if (correct != null) answeredQuestions++;
            Node node = q.getSectionId() == null ? null : byId.get(q.getSectionId());
            if (node == null) {
                unmappedQuestions++;
                continue;
            }
            for (Node a = node; a != null; a = a.parent) {
                a.questionCount++;
                if (correct != null) {
                    a.answered++;
                    if (correct) a.correct++; else a.wrong++;
                }
            }
        }

        // 4. 闪卡（ACTIVE，按 sectionId 归属；到期口径与 countDueForDoc 一致）
        List<Flashcard> cards = flashcardMapper.selectList(new LambdaQueryWrapper<Flashcard>()
                .select(Flashcard::getId, Flashcard::getSectionId, Flashcard::getNextReviewAt)
                .eq(Flashcard::getDocId, docId)
                .eq(Flashcard::getUserId, userId)
                .eq(Flashcard::getStatus, "ACTIVE"));
        long unmappedCards = 0;
        for (Flashcard fc : cards) {
            Node node = fc.getSectionId() == null ? null : byId.get(fc.getSectionId());
            if (node == null) {
                unmappedCards++;
                continue;
            }
            boolean due = fc.getNextReviewAt() == null || !fc.getNextReviewAt().isAfter(now);
            for (Node a = node; a != null; a = a.parent) {
                a.cardCount++;
                if (due) a.dueCards++;
            }
        }

        List<ChapterNode> chapters = roots.stream().map(this::toDto).toList();
        return ChapterMasteryResponse.builder()
                .docId(docId)
                .docName(docName)
                .hasOutline(outline != null && !roots.isEmpty())
                .totalQuestions(quizzes.size())
                .answeredQuestions(answeredQuestions)
                .unmappedQuestions(unmappedQuestions)
                .unmappedCards(unmappedCards)
                .chapters(chapters)
                .build();
    }

    /** 按 createdAt、id 升序回放 QUIZ 作答，后写覆盖先写，得到每题最新结果 */
    private Map<Long, Boolean> latestAnswers(Long userId, Long docId, Set<Long> deckIds) {
        LambdaQueryWrapper<QuizAttempt> query = new LambdaQueryWrapper<QuizAttempt>()
                .select(QuizAttempt::getId, QuizAttempt::getAttemptType,
                        QuizAttempt::getAnswerDetails, QuizAttempt::getCreatedAt)
                .eq(QuizAttempt::getUserId, userId)
                .eq(QuizAttempt::getAttemptType, "QUIZ")
                .and(scope -> {
                    scope.eq(QuizAttempt::getDocId, docId);
                    // 学科卡组作答的 docId 为 null，但题目仍保留真实 docId。
                    // 只查含本文档题目的卡组，最终只消费上面自有题目的作答结果。
                    if (!deckIds.isEmpty()) scope.or().in(QuizAttempt::getDeckId, deckIds);
                });
        List<QuizAttempt> attempts = quizAttemptMapper.selectList(query);
        List<QuizAttempt> sorted = new ArrayList<>(attempts);
        sorted.sort(Comparator
                .comparing(QuizAttempt::getCreatedAt, Comparator.nullsFirst(Comparator.<LocalDateTime>naturalOrder()))
                .thenComparing(QuizAttempt::getId, Comparator.nullsFirst(Comparator.<Long>naturalOrder())));

        Map<Long, Boolean> latest = new HashMap<>();
        for (QuizAttempt a : sorted) {
            if (!"QUIZ".equals(a.getAttemptType())) continue; // 防御：REVIEW/EXAM 不计入
            latest.putAll(parseDetails(a.getAnswerDetails()));
        }
        return latest;
    }

    /** 解析 answer_details: [{quizId, selectedAnswer, correct}]；非法内容返回空 */
    Map<Long, Boolean> parseDetails(String json) {
        Map<Long, Boolean> result = new LinkedHashMap<>();
        if (json == null || json.isBlank()) return result;
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isArray()) return result;
            for (JsonNode d : root) {
                JsonNode qid = d.get("quizId");
                JsonNode c = d.get("correct");
                if (qid == null || c == null || qid.isNull() || c.isNull()) continue;
                Long quizId = qid.isNumber() ? qid.asLong() : parseLongOrNull(qid.asText());
                if (quizId == null) continue;
                if (!c.isBoolean() && !"true".equalsIgnoreCase(c.asText())
                        && !"false".equalsIgnoreCase(c.asText())) continue;
                boolean correct = c.isBoolean() ? c.asBoolean() : "true".equalsIgnoreCase(c.asText());
                result.put(quizId, correct);
            }
        } catch (Exception e) {
            log.warn("[章节掌握度] answer_details 解析失败，忽略该次作答: {}", e.getMessage());
        }
        return result;
    }

    /** 解析大纲章节树；byId 仅登记首次出现的 id（重复 id 不重复归属） */
    private List<Node> parseSections(String json, Map<String, Node> byId) {
        if (json == null || json.isBlank()) return List.of();
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode sections = root == null ? null : root.get("sections");
            if (sections == null || !sections.isArray()) return List.of();
            List<Node> roots = new ArrayList<>();
            for (JsonNode s : sections) {
                Node n = parseNode(s, null, 1, byId);
                if (n != null) roots.add(n);
            }
            return roots;
        } catch (Exception e) {
            log.warn("[章节掌握度] 大纲 JSON 解析失败，按无大纲处理: {}", e.getMessage());
            return List.of();
        }
    }

    private Node parseNode(JsonNode n, Node parent, int depth, Map<String, Node> byId) {
        if (n == null || !n.isObject()) return null;
        JsonNode idNode = n.get("id");
        String id = idNode != null && (idNode.isTextual() || idNode.isNumber()) ? idNode.asText() : null;
        JsonNode titleNode = n.get("title");
        String title = titleNode != null && titleNode.isTextual() ? titleNode.asText() : "";
        JsonNode levelNode = n.get("level");
        int level = levelNode != null && levelNode.canConvertToInt() ? levelNode.asInt() : depth;

        Node node = new Node(id, title, level, parent);
        if (id != null && !id.isBlank()) byId.putIfAbsent(id, node);
        JsonNode children = n.get("children");
        if (depth < MAX_DEPTH && children != null && children.isArray()) {
            for (JsonNode c : children) {
                Node child = parseNode(c, node, depth + 1, byId);
                if (child != null) node.children.add(child);
            }
        }
        return node;
    }

    private ChapterNode toDto(Node n) {
        String status;
        if (n.questionCount == 0) status = "NO_QUESTIONS";
        else if (n.answered == 0) status = "NOT_PRACTICED";
        else if (n.answered == n.questionCount && accuracy(n) >= MASTERED_ACCURACY) status = "MASTERED";
        else status = "LEARNING";

        return ChapterNode.builder()
                .sectionId(n.id)
                .title(n.title)
                .level(n.level)
                .questionCount(n.questionCount)
                .answered(n.answered)
                .wrong(n.wrong)
                .accuracy(n.answered > 0 ? accuracy(n) : null)
                .cardCount(n.cardCount)
                .dueCards(n.dueCards)
                .status(status)
                .children(n.children.stream().map(this::toDto).toList())
                .build();
    }

    private static double accuracy(Node n) {
        return n.answered > 0 ? Math.round(n.correct * 1000.0 / n.answered) / 10.0 : 0.0;
    }

    private static Long parseLongOrNull(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** 可变计数节点（仅服务内部使用） */
    static final class Node {
        final String id;
        final String title;
        final int level;
        final Node parent;
        final List<Node> children = new ArrayList<>();
        long questionCount;
        long answered;
        long correct;
        long wrong;
        long cardCount;
        long dueCards;

        Node(String id, String title, int level, Node parent) {
            this.id = id;
            this.title = title;
            this.level = level;
            this.parent = parent;
        }
    }
}
