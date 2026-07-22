package com.edumerge.service;

import com.edumerge.ai.AiFlashcardGenerator;
import com.edumerge.ai.AiQuizGenerator;
import com.edumerge.ai.prompt.PromptPackBuilder;
import com.edumerge.dto.ChapterGenerateRequest;
import com.edumerge.entity.Document;
import com.edumerge.entity.Flashcard;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.SectionCoverage;
import com.edumerge.dto.SectionCoverageResponse;
import com.edumerge.enums.ExamTrack;
import com.edumerge.enums.StudyMode;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.SectionCoverageMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 章节覆盖生成编排服务 — Phase 1 核心
 *
 * 编排流程:
 * 1. 锁定章节 (GENERATING)
 * 2. 加载大纲范围
 * 3. 组装 Exam Prompt
 * 4. 分批调用 LLM 生成
 * 5. 入库 + 更新 coverage 计数
 * 6. 解锁章节 (READY/PARTIAL/FAILED)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChapterGenerateService {

    private final AiFlashcardGenerator flashcardGenerator;
    private final AiQuizGenerator quizGenerator;
    private final SectionCoverageService coverageService;
    private final SectionCoverageMapper coverageMapper;
    private final DocumentMapper documentMapper;

    /**
     * 单章一键生成 (同步)
     */
    public Map<String, Object> generate(Long docId, Long userId, String sectionId,
                                         ChapterGenerateRequest req) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sectionId", sectionId);

        // 1. 获取章节覆盖行
        SectionCoverage sc = coverageMapper.selectOne(
                new LambdaQueryWrapper<SectionCoverage>()
                        .eq(SectionCoverage::getDocId, docId)
                        .eq(SectionCoverage::getSectionId, sectionId));
        if (sc == null) {
            result.put("error", "章节覆盖未初始化，请先生成大纲");
            return result;
        }

        // 2. 防并发锁
        if (!coverageService.lockForGeneration(docId, sectionId)) {
            result.put("error", "该章节正在生成中，请稍后再试");
            return result;
        }

        // 3. 读取文档信息
        Document doc = documentMapper.selectById(docId);
        String docUuid = doc != null ? doc.getDocumentId() : null;
        String studyMode = req.getStudyMode() != null ? req.getStudyMode()
                : (doc != null && doc.getStudyMode() != null ? doc.getStudyMode() : "UNDERSTAND");
        String examTrack = req.getExamTrack() != null ? req.getExamTrack() : doc.getExamTrack();

        // 4. 确定产量
        int quizTarget = req.getTargetQuizCount() != null ? req.getTargetQuizCount()
                : sc.getQuizTarget();
        int cardTarget = req.getTargetCardCount() != null ? req.getTargetCardCount()
                : sc.getCardTarget();

        // 安全上限
        quizTarget = Math.min(quizTarget, 50);
        cardTarget = Math.min(cardTarget, 60);

        List<String> contentTypes = req.getContentTypes();
        if (contentTypes == null || contentTypes.isEmpty()) {
            contentTypes = Arrays.asList("QUIZ", "FLASHCARD");
        }

        int quizzesGenerated = 0;
        int cardsGenerated = 0;
        List<String> coveredConcepts = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Long quizDeckId = null;
        Long cardDeckId = null;

        try {
            // 5. 生成测验
            if (contentTypes.contains("QUIZ") && quizTarget > 0) {
                try {
                    List<Quiz> quizzes = generateQuizzes(docId, userId, docUuid,
                            sc, studyMode, examTrack, quizTarget, coveredConcepts);
                    quizzesGenerated = quizzes.size();
                    if (!quizzes.isEmpty()) {
                        quizDeckId = quizzes.get(0).getDeckId();
                    }
                    if (quizzesGenerated < quizTarget * 0.6) {
                        warnings.add("测验仅生成 " + quizzesGenerated + "/" + quizTarget + " 题，章节上下文可能不足");
                    }
                } catch (Exception e) {
                    log.error("章节测验生成失败: sectionId={}, error={}", sectionId, e.getMessage());
                    warnings.add("测验生成失败: " + e.getMessage());
                }
            }

            // 6. 生成闪卡
            if (contentTypes.contains("FLASHCARD") && cardTarget > 0) {
                try {
                    List<Flashcard> cards = generateFlashcards(docId, userId, docUuid,
                            sc, studyMode, examTrack, cardTarget, coveredConcepts);
                    cardsGenerated = cards.size();
                    if (!cards.isEmpty()) {
                        cardDeckId = cards.get(0).getDeckId();
                    }
                    if (cardsGenerated < cardTarget * 0.6) {
                        warnings.add("闪卡仅生成 " + cardsGenerated + "/" + cardTarget + " 张，章节上下文可能不足");
                    }
                } catch (Exception e) {
                    log.error("章节闪卡生成失败: sectionId={}, error={}", sectionId, e.getMessage());
                    warnings.add("闪卡生成失败: " + e.getMessage());
                }
            }

            // 7. 更新覆盖状态
            String newStatus = (quizzesGenerated + cardsGenerated >= (quizTarget + cardTarget) * 0.6)
                    ? "READY" : "PARTIAL";
            coverageService.updateCounts(docId, sectionId, quizzesGenerated, cardsGenerated, newStatus, coveredConcepts);

        } catch (Exception e) {
            log.error("章节生成异常: sectionId={}, error={}", sectionId, e.getMessage(), e);
            coverageService.unlockCoverage(docId, sectionId, "FAILED");
            result.put("error", "生成失败: " + e.getMessage());
            return result;
        }

        result.put("sectionTitle", sc.getSectionTitle());
        result.put("quizDeckId", quizDeckId);
        result.put("cardDeckId", cardDeckId);
        result.put("quizzesGenerated", quizzesGenerated);
        result.put("cardsGenerated", cardsGenerated);
        result.put("coverage", Map.of(
                "status", "READY".equals(coverageService.getSections(docId).getSections()
                        .stream().filter(s -> s.getSectionId().equals(sectionId)).findFirst()
                        .map(SectionCoverageResponse.SectionItem::getStatus).orElse("PARTIAL")),
                "mastery", 12
        ));
        if (!warnings.isEmpty()) {
            result.put("warnings", warnings);
        }

        log.info("Chapter generation complete: docId={}, sectionId={}, quizzes={}, cards={}",
                docId, sectionId, quizzesGenerated, cardsGenerated);
        return result;
    }

    private List<Quiz> generateQuizzes(Long docId, Long userId, String docUuid,
                                        SectionCoverage sc, String studyMode,
                                        String examTrack, int target,
                                        List<String> coveredConcepts) {
        // 对 EXAM 模式，使用覆盖模式（按 chunk 范围）
        if ("EXAM".equalsIgnoreCase(studyMode)) {
            return quizGenerator.generateExam(
                    docId, userId, docUuid,
                    sc.getStartChunk(), sc.getEndChunk(),
                    studyMode, examTrack,
                    sc.getSectionTitle(),
                    sc.getSectionId(),
                    target,
                    coveredConcepts);
        }
        // UNDERSTAND 模式走现有路径
        return quizGenerator.generate(docId, userId, docUuid,
                List.of(), null, sc.getStartChunk(), sc.getEndChunk());
    }

    private List<Flashcard> generateFlashcards(Long docId, Long userId, String docUuid,
                                                SectionCoverage sc, String studyMode,
                                                String examTrack, int target,
                                                List<String> coveredConcepts) {
        if ("EXAM".equalsIgnoreCase(studyMode)) {
            return flashcardGenerator.generateExam(
                    docId, userId, docUuid,
                    sc.getStartChunk(), sc.getEndChunk(),
                    studyMode, examTrack,
                    sc.getSectionTitle(),
                    sc.getSectionId(),
                    target,
                    coveredConcepts);
        }
        return flashcardGenerator.generate(docId, userId, docUuid,
                List.of(), null, sc.getStartChunk(), sc.getEndChunk());
    }

}
