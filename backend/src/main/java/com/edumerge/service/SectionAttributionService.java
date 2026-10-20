package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.Quiz;
import com.edumerge.mapper.CardDeckMapper;
import com.edumerge.mapper.DocumentOutlineMapper;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.mapper.QuizMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 将普通章节生成的资产关联到真实大纲节点。只接受单章且范围一致的选择；
 * 全书、多章、历史无来源的资产保持未归属，不猜测或均摊掌握度。
 * 所有写入在 AI 完成后发生，这里的短事务不包含模型/向量库调用。
 */
@Slf4j
@Service
public class SectionAttributionService {
    private final DocumentOutlineMapper outlines;
    private final CardDeckMapper decks;
    private final QuizMapper quizzes;
    private final FlashcardMapper cards;
    private final ObjectMapper json;

    public SectionAttributionService(DocumentOutlineMapper outlines, CardDeckMapper decks,
                                     QuizMapper quizzes, FlashcardMapper cards, ObjectMapper json) {
        this.outlines = outlines;
        this.decks = decks;
        this.quizzes = quizzes;
        this.cards = cards;
        this.json = json;
    }

    @Transactional
    public void attributeQuizzes(Long docId, Long userId, Long deckId, List<Quiz> generated,
                                  String sectionContext, Integer start, Integer end) {
        String section = resolve(docId, sectionContext, start, end);
        if (section == null || generated.isEmpty()) return;
        List<Long> ids = generated.stream().map(Quiz::getId).toList();
        quizzes.update(null, new LambdaUpdateWrapper<Quiz>()
                .eq(Quiz::getDocId, docId).eq(Quiz::getUserId, userId)
                .eq(Quiz::getDeckId, deckId).in(Quiz::getId, ids).set(Quiz::getSectionId, section));
        assignDeck(docId, deckId, section);
        generated.forEach(q -> q.setSectionId(section));
    }

    @Transactional
    public void attributeCards(Long docId, Long userId, Long deckId, List<Flashcard> generated,
                                String sectionContext, Integer start, Integer end) {
        String section = resolve(docId, sectionContext, start, end);
        if (section == null || generated.isEmpty()) return;
        List<Long> ids = generated.stream().map(Flashcard::getId).toList();
        cards.update(null, new LambdaUpdateWrapper<Flashcard>()
                .eq(Flashcard::getDocId, docId).eq(Flashcard::getUserId, userId)
                .eq(Flashcard::getDeckId, deckId).in(Flashcard::getId, ids).set(Flashcard::getSectionId, section));
        assignDeck(docId, deckId, section);
        generated.forEach(c -> c.setSectionId(section));
    }

    private void assignDeck(Long docId, Long deckId, String section) {
        decks.update(null, new LambdaUpdateWrapper<CardDeck>()
                .eq(CardDeck::getId, deckId).eq(CardDeck::getDocId, docId)
                .set(CardDeck::getSectionId, section));
    }

    public record SectionScope(String id, String title, Integer startChunk, Integer endChunk) { }

    /** 变式重练同样复用已保存大纲，不能只依赖 EXAM 专用 section_coverage。 */
    @Transactional(readOnly = true)
    public SectionScope findScope(Long docId, String sectionId) {
        if (sectionId == null || sectionId.isBlank()) return null;
        DocumentOutline outline = outlines.selectOne(new LambdaQueryWrapper<DocumentOutline>()
                .eq(DocumentOutline::getDocId, docId).last("LIMIT 1"));
        if (outline == null) return null;
        try {
            List<JsonNode> nodes = new ArrayList<>();
            collect(json.readTree(outline.getOutlineJson()).path("sections"), nodes, 0);
            List<JsonNode> matches = nodes.stream().filter(n -> sectionId.equals(n.path("id").asText())).toList();
            if (matches.size() != 1) return null;
            JsonNode node = matches.get(0);
            Integer start = node.path("startChunk").isIntegralNumber() ? node.path("startChunk").asInt() : null;
            Integer end = node.path("endChunk").isIntegralNumber() ? node.path("endChunk").asInt() : null;
            if (start == null || end == null || start < 0 || end < start) return null;
            return new SectionScope(sectionId, node.path("title").asText(), start, end);
        } catch (Exception e) {
            log.warn("章节范围解析失败，变式仅使用原题来源片段");
            return null;
        }
    }

    private String resolve(Long docId, String context, Integer start, Integer end) {
        if (context == null || context.isBlank()) return null;
        DocumentOutline outline = outlines.selectOne(new LambdaQueryWrapper<DocumentOutline>()
                .eq(DocumentOutline::getDocId, docId).last("LIMIT 1"));
        return outline == null ? null : resolveSection(outline.getOutlineJson(), context, start, end);
    }

    String resolveSection(String outlineJson, String context, Integer start, Integer end) {
        if (outlineJson == null || context == null || context.isBlank()
                || context.contains(";") || context.contains("\n")) return null;
        String candidate = context.strip().split("\\s+", 2)[0];
        try {
            List<JsonNode> nodes = new ArrayList<>();
            collect(json.readTree(outlineJson).path("sections"), nodes, 0);
            List<JsonNode> matches = nodes.stream().filter(n -> candidate.equals(n.path("id").asText())).toList();
            if (matches.size() != 1) return null;
            JsonNode node = matches.get(0);
            // 同名 id 但调用方给了更大/更小的范围时也不能假称是完整的同一章节。
            if (start != null && (!node.path("startChunk").isIntegralNumber()
                    || node.path("startChunk").asInt() != start)) return null;
            if (end != null && (!node.path("endChunk").isIntegralNumber()
                    || node.path("endChunk").asInt() != end)) return null;
            return candidate;
        } catch (Exception e) {
            log.warn("章节归属解析失败，保留未归属状态");
            return null;
        }
    }

    private void collect(JsonNode nodes, List<JsonNode> result, int depth) {
        if (!nodes.isArray() || depth > 8) return;
        for (JsonNode node : nodes) {
            result.add(node);
            collect(node.path("children"), result, depth + 1);
        }
    }
}
