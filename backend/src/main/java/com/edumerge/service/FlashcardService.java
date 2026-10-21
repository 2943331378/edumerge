package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.ai.AiFlashcardGenerator;
import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.entity.Document;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.FlashcardReviewLog;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.FlashcardReviewLogMapper;
import com.edumerge.security.SecurityUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 学习卡片业务服务 — CRUD + SM-2 间隔重复 + AI 生成
 */
@Slf4j
@Service
public class FlashcardService {

    private final FlashcardMapper flashcardMapper;
    private final FlashcardReviewLogMapper reviewLogMapper;
    private final AiFlashcardGenerator aiFlashcardGenerator;
    private final SessionService sessionService;
    private final DocumentService documentService;
    private final StatsService statsService;
    private final LearnerMemoryService learnerMemoryService;
    private final SubjectService subjectService;
    private final CardDeckService cardDeckService;
    private final com.edumerge.mapper.CardDeckMapper cardDeckMapper;

    @Autowired
    public FlashcardService(FlashcardMapper flashcardMapper,
                            FlashcardReviewLogMapper reviewLogMapper,
                            AiFlashcardGenerator aiFlashcardGenerator,
                            SessionService sessionService,
                            DocumentService documentService,
                            StatsService statsService,
                            LearnerMemoryService learnerMemoryService,
                            SubjectService subjectService,
                            CardDeckService cardDeckService,
                            com.edumerge.mapper.CardDeckMapper cardDeckMapper) {
        this.flashcardMapper = flashcardMapper;
        this.reviewLogMapper = reviewLogMapper;
        this.aiFlashcardGenerator = aiFlashcardGenerator;
        this.sessionService = sessionService;
        this.documentService = documentService;
        this.statsService = statsService;
        this.learnerMemoryService = learnerMemoryService;
        this.subjectService = subjectService;
        this.cardDeckService = cardDeckService;
        this.cardDeckMapper = cardDeckMapper;
    }

    // ═══════ CRUD ═══════

    @Transactional(readOnly = true)
    public List<Flashcard> listByDocId(Long docId) {
        return flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>()
                        .eq(Flashcard::getDocId, docId)
                        .orderByAsc(Flashcard::getId)
                        .last("LIMIT 500"));
    }

    @Transactional
    public Flashcard create(Flashcard card) {
        flashcardMapper.insert(card);
        log.info("学习卡片已创建: id={}, docId={}", card.getId(), card.getDocId());
        return card;
    }

    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public void batchCreate(List<Flashcard> cards) {
        if (!cards.isEmpty()) {
            flashcardMapper.insert(cards, 50);
            log.info("批量创建学习卡片完成: 数量={}", cards.size());
        }
    }

    @Transactional(readOnly = true)
    public List<Flashcard> listByDeckId(Long deckId) {
        return flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>()
                        .eq(Flashcard::getDeckId, deckId)
                        .orderByAsc(Flashcard::getId));
    }

    @Transactional(readOnly = true)
    public List<Flashcard> listImportantByDocId(Long docId) {
        return flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>()
                        .eq(Flashcard::getDocId, docId)
                        .eq(Flashcard::getIsImportant, 1)
                        .orderByAsc(Flashcard::getId));
    }

    @Transactional(readOnly = true)
    public List<Flashcard> listImportantByDeckId(Long deckId) {
        return flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>()
                        .eq(Flashcard::getDeckId, deckId)
                        .eq(Flashcard::getIsImportant, 1)
                        .orderByAsc(Flashcard::getId));
    }

    /**
     * 切换卡片重要标记
     */
    @Transactional
    public Flashcard toggleImportant(Long id) {
        verifyOwnership(id);
        Flashcard card = getById(id);
        if (card == null) throw new IllegalArgumentException("卡片不存在: " + id);
        int newVal = (card.getIsImportant() != null && card.getIsImportant() == 1) ? 0 : 1;
        card.setIsImportant(newVal);
        flashcardMapper.updateById(card);
        log.info("卡片重要标记已切换: id={}, isImportant={}", id, newVal);
        return card;
    }

    @Transactional
    public void updateById(Flashcard card) {
        verifyOwnership(card.getId());
        flashcardMapper.updateById(card);
        log.info("学习卡片已更新: id={}", card.getId());
    }

    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public int deleteById(Long id) {
        verifyOwnership(id);
        int rows = flashcardMapper.deleteById(id);
        if (rows > 0) log.info("学习卡片已删除: id={}", id);
        return rows;
    }

    private void verifyOwnership(Long cardId) {
        Flashcard card = getById(cardId);
        if (card == null) throw new IllegalArgumentException("卡片不存在: " + cardId);
        Long userId = SecurityUtils.getCurrentUserId();
        Document doc = documentService.getById(card.getDocId());
        if (doc == null || !doc.getUserId().equals(userId)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权操作此卡片");
        }
    }

    @Transactional(readOnly = true)
    public Flashcard getById(Long id) {
        return flashcardMapper.selectById(id);
    }

    /** sessionId → docId 委托 */
    public Long resolveDocId(Long sessionId) {
        return sessionService.resolveDocId(sessionId);
    }

    // ═══════ AI 生成 ═══════

    /**
     * 生成学习卡片（支持 sessionId 或 docId+docUuid 两种入参）
     *
     * @return 生成的卡片列表
     * @throws IllegalArgumentException 参数校验失败
     */
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public List<Flashcard> generate(String docIdStr, String docUuid, String sessionIdStr, String sectionContext, Integer startChunk, Integer endChunk) {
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

        // 加载已有卡片，传问题列表给 AI 以避免重复
        List<String> existingQuestions = listByDocId(docId).stream()
                .map(Flashcard::getQuestion).toList();

        List<Flashcard> cards = aiFlashcardGenerator.generate(docId, userId, docUuid, existingQuestions, sectionContext, startChunk, endChunk);
        if (cards.isEmpty()) {
            throw new IllegalStateException("未检索到文档内容，生成失败");
        }
        return cards;
    }

    /**
     * 学科级生成：创建一个跨文档学科卡组，逐文档扇出生成写入同一卡组。
     * 卡片保留各自真实 docId（SM-2 复习日志链路不受影响），卡组挂 subjectId。
     */
    @CacheEvict(cacheNames = {"dashboard", "stats"}, allEntries = true)
    public List<Flashcard> generateForSubject(Long subjectId) {
        com.edumerge.entity.Subject subject = subjectService.verifyOwnership(subjectId);
        Long userId = SecurityUtils.getCurrentUserId();
        List<Document> docs = subjectService.listDocuments(subjectId).stream()
                .filter(d -> "COMPLETED".equals(d.getStatus()))
                .filter(d -> d.getDocumentId() != null && !d.getDocumentId().isBlank())
                .toList();
        if (docs.isEmpty()) {
            throw new PreconditionFailedException("该学科下暂无可用文档（需至少一份处理完成的文档）");
        }

        String deckTitle = subject.getName() + " 综合闪卡 "
                + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"));
        Long deckId = cardDeckService.createForSubject(subjectId, "FLASHCARD", deckTitle).getId();

        // 去重：同学科历史卡组的所有卡片问题（跨文档）
        List<com.edumerge.entity.CardDeck> decks = cardDeckMapper.selectList(
                new LambdaQueryWrapper<com.edumerge.entity.CardDeck>()
                        .eq(com.edumerge.entity.CardDeck::getSubjectId, subjectId)
                        .eq(com.edumerge.entity.CardDeck::getType, "FLASHCARD"));
        List<String> existingQuestions = new java.util.ArrayList<>();
        if (!decks.isEmpty()) {
            List<Long> deckIds = decks.stream().map(com.edumerge.entity.CardDeck::getId).toList();
            existingQuestions.addAll(flashcardMapper.selectList(new LambdaQueryWrapper<Flashcard>()
                            .in(Flashcard::getDeckId, deckIds)
                            .orderByAsc(Flashcard::getId)
                            .last("LIMIT 200"))
                    .stream().map(Flashcard::getQuestion).filter(q -> q != null).toList());
        }

        List<Flashcard> all = new java.util.ArrayList<>();
        for (Document doc : docs) {
            try {
                List<Flashcard> part = aiFlashcardGenerator.generateIntoDeck(
                        doc.getId(), userId, doc.getDocumentId(), existingQuestions, deckId);
                part.forEach(c -> existingQuestions.add(c.getQuestion()));
                all.addAll(part);
            } catch (Exception e) {
                log.warn("学科扇出生成失败（跳过该文档）: subjectId={}, docId={}, err={}", subjectId, doc.getId(), e.getMessage());
            }
        }
        if (all.isEmpty()) {
            cardDeckService.delete(deckId);
            throw new IllegalStateException("未检索到文档内容，生成失败");
        }
        log.info("学科级闪卡生成完成: subjectId={}, deckId={}, 文档数={}, 卡数={}", subjectId, deckId, docs.size(), all.size());
        return all;
    }

    // ═══════ SM-2 间隔重复 ═══════

    /**
     * SM-2 间隔重复: 执行自评并更新卡片复习参数
     *
     * @param cardId 卡片 ID
     * @param quality 自评分数: 1=忘了 2=模糊 3=记住 4=秒答
     * @param userId 当前用户 ID（用于记录复习日志）
     * @return 更新后的卡片
     */
    @Transactional
    @CacheEvict(cacheNames = {"dashboard", "learningStats"}, key = "#userId")
    public Flashcard review(Long cardId, int quality, Long userId) {
        Flashcard card = getById(cardId);
        if (card == null) throw new IllegalArgumentException("卡片不存在: " + cardId);

        double oldEF = card.getEaseFactor() != null ? card.getEaseFactor() : 2.5;
        int oldInterval = card.getReviewInterval() != null ? card.getReviewInterval() : 0;

        // SM-2 公式（适配 1-4 量表）: EF' = max(1.3, EF + (0.1 - (4-q)*(0.08 + (4-q)*0.02)))
        // quality: 1=忘了 2=模糊 3=记住 4=秒答；原版 SM-2 用 0-5 量表，此处映射为 4-q
        double newEF = Math.max(1.3, oldEF + (0.1 - (5 - quality) * (0.08 + (5 - quality) * 0.02)));

        int newInterval;
        if (quality < 3) {
            newInterval = 1; // 忘了/模糊: 1 天后重来
        } else if (oldInterval == 0) {
            newInterval = 1;
        } else if (oldInterval == 1) {
            newInterval = 6;
        } else {
            newInterval = (int) Math.round(oldInterval * newEF);
        }

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime nextReview = now.plusDays(newInterval);

        // 更新卡片
        card.setEaseFactor(newEF);
        card.setReviewInterval(newInterval);
        card.setNextReviewAt(nextReview);
        card.setReviewCount((card.getReviewCount() != null ? card.getReviewCount() : 0) + 1);
        card.setLastReviewedAt(now);
        updateById(card);

        // 记录复习日志
        FlashcardReviewLog reviewLog = FlashcardReviewLog.builder()
                .userId(userId)
                .flashcardId(cardId)
                .quality(quality)
                .easeFactor(newEF)
                .reviewInterval(newInterval)
                .nextReviewAt(nextReview)
                .build();
        reviewLogMapper.insert(reviewLog);
        statsService.clearRecapCache(userId);

        // Phase 3: quality ≤ 2 写入 learner_memory
        if (quality <= 2) {
            try {
                learnerMemoryService.onWeakCard(userId, card, quality);
            } catch (Exception e) {
                log.warn("记忆写入失败 (weak card): {}", e.getMessage());
            }
        }

        log.info("SM-2 复习完成: cardId={}, quality={}, newEF={}, newInterval={}天, nextReview={}",
                cardId, quality, String.format("%.2f", newEF), newInterval, nextReview);
        return card;
    }

    /**
     * 查询到期需复习的卡片:
     * - nextReviewAt <= now (已到复习时间)
     * - 或 nextReviewAt 为 null 且 reviewCount == 0 (新卡片从未复习过)
     */
    @Transactional(readOnly = true)
    public List<Flashcard> listDueCards(Long docId) {
        // 跳过已归档文档的到期卡片
        Document doc = documentService.getById(docId);
        if (doc != null && doc.getArchived() != null && doc.getArchived() == 1) return List.of();

        LocalDateTime now = LocalDateTime.now();
        return flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>()
                        .eq(Flashcard::getDocId, docId)
                        .eq(Flashcard::getStatus, "ACTIVE")
                        .and(w -> w
                                .le(Flashcard::getNextReviewAt, now)
                                .or()
                                .isNull(Flashcard::getNextReviewAt)
                        )
                        .orderByAsc(Flashcard::getNextReviewAt));
    }

    /** 学科级到期卡片：学科内全部文档的到期闪卡合并（SM-2 复习链路不受影响） */
    public List<Flashcard> listDueCardsBySubject(Long subjectId) {
        subjectService.verifyOwnership(subjectId);
        List<Long> docIds = subjectService.listDocumentIds(subjectId);
        if (docIds.isEmpty()) return List.of();

        LocalDateTime now = LocalDateTime.now();
        return flashcardMapper.selectList(
                new LambdaQueryWrapper<Flashcard>()
                        .in(Flashcard::getDocId, docIds)
                        .eq(Flashcard::getStatus, "ACTIVE")
                        .and(w -> w
                                .le(Flashcard::getNextReviewAt, now)
                                .or()
                                .isNull(Flashcard::getNextReviewAt)
                        )
                        .orderByAsc(Flashcard::getNextReviewAt)
                        .last("LIMIT 200"));
    }
}
