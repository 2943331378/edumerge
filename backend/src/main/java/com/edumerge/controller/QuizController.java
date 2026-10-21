package com.edumerge.controller;

import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.common.result.Result;
import com.edumerge.dto.*;
import com.edumerge.entity.CardDeck;
import com.edumerge.entity.Quiz;
import com.edumerge.entity.QuizAttempt;
import com.edumerge.service.CardDeckService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.QuizService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 测试题接口 — 业务逻辑委托给 QuizService
 */
@Slf4j
@RestController
@RequestMapping("/quizzes")
public class QuizController {

    private final QuizService quizService;
    private final DocumentService documentService;
    private final CardDeckService cardDeckService;
    private final com.edumerge.service.SubjectService subjectService;

    @Autowired
    public QuizController(QuizService quizService, DocumentService documentService,
                          CardDeckService cardDeckService,
                          com.edumerge.service.SubjectService subjectService) {
        this.quizService = quizService;
        this.documentService = documentService;
        this.cardDeckService = cardDeckService;
        this.subjectService = subjectService;
    }

    @PostMapping("/generate")
    public Result<List<QuizResponse>> generate(@RequestBody GenerateRequest body) {
        if (Boolean.TRUE.equals(body.getVariateFromErrors()) && body.getSubjectId() != null) {
            throw new PreconditionFailedException("错题变式仅支持文档模式");
        }
        // 学科级生成（跨文档扇出）
        if (body.getSubjectId() != null) {
            List<Quiz> subjectQuizzes = quizService.generateForSubject(body.getSubjectId());
            return Result.success("学科综合测验生成成功", DtoMapper.toQuizResponseList(subjectQuizzes));
        }
        if (body.getDocId() == null || body.getDocId().isBlank()) {
            throw new PreconditionFailedException("docId 不能为空");
        }
        // 错题变式（B4）：服务端自行解析文档与错题，忽略客户端 docUuid/sessionId/sectionContext/chunk 范围
        if (Boolean.TRUE.equals(body.getVariateFromErrors())) {
            List<Quiz> variants = quizService.generateVariations(Long.parseLong(body.getDocId()), body.getErrorQuizIds());
            return Result.success("错题变式题生成成功", DtoMapper.toQuizResponseList(variants));
        }
        documentService.verifyOwnership(Long.parseLong(body.getDocId()));
        Integer startChunk = body.getStartChunk() != null ? Integer.parseInt(body.getStartChunk()) : null;
        Integer endChunk = body.getEndChunk() != null ? Integer.parseInt(body.getEndChunk()) : null;
        List<Quiz> quizzes = quizService.generate(
                body.getDocId(), body.getDocUuid(), body.getSessionId(), body.getSectionContext(), startChunk, endChunk);
        return Result.success("测试题生成成功", DtoMapper.toQuizResponseList(quizzes));
    }

    @GetMapping
    public Result<List<QuizResponse>> list(@RequestParam(required = false) Long docId,
                                            @RequestParam(required = false) Long sessionId,
                                            @RequestParam(required = false) Long deckId) {
        List<Quiz> quizzes;
        if (deckId != null) {
            CardDeck deck = cardDeckService.getById(deckId);
            if (deck == null) throw new IllegalArgumentException("卡片组不存在: " + deckId);
            if (deck.getSubjectId() != null) {
                subjectService.verifyOwnership(deck.getSubjectId());
            } else {
                documentService.verifyOwnership(deck.getDocId());
            }
            quizzes = quizService.listByDeckId(deckId);
        }
        else {
            if (sessionId != null) docId = quizService.resolveDocId(sessionId);
            if (docId != null) documentService.verifyOwnership(docId);
            quizzes = docId != null ? quizService.listByDocId(docId) : List.of();
        }
        return Result.success(DtoMapper.toQuizResponseList(quizzes));
    }

    @PostMapping("/attempts")
    public Result<QuizAttemptResponse> saveAttempt(@RequestBody QuizAttempt attempt) {
        // 学科级卡组答题 docId 为空，归属校验在 service 内按 deck 维度完成
        if (attempt.getDocId() != null) {
            documentService.verifyOwnership(attempt.getDocId());
        }
        return Result.success("答题记录已保存", DtoMapper.toResponse(quizService.saveAttempt(attempt)));
    }

    @GetMapping("/attempts")
    public Result<List<QuizAttemptResponse>> listAttempts(@RequestParam(required = false) Long docId,
                                                          @RequestParam(required = false) Long subjectId,
                                                          @RequestParam(defaultValue = "50") int limit) {
        if (subjectId != null) {
            return Result.success(DtoMapper.toQuizAttemptResponseList(quizService.listAttemptsBySubject(subjectId, limit)));
        }
        if (docId == null) throw new IllegalArgumentException("docId/subjectId 至少提供一个");
        documentService.verifyOwnership(docId);
        // limit 上限保护，避免一次拉全量历史（#31 分页）
        int safeLimit = Math.min(Math.max(limit, 1), 100);
        return Result.success(DtoMapper.toQuizAttemptResponseList(quizService.listAttempts(docId, safeLimit)));
    }

    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody UpdateQuizRequest req) {
        Quiz quiz = new Quiz();
        quiz.setId(id);
        quiz.setQuestion(req.getQuestion());
        quiz.setOptions(req.getOptions());
        quiz.setAnswer(req.getAnswer());
        quiz.setExplanation(req.getExplanation());
        quiz.setStatus(req.getStatus());
        quiz.setDifficulty(req.getDifficulty());
        quizService.updateById(quiz);
        return Result.success("题目已更新", null);
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        if (quizService.deleteById(id) == 0) return Result.fail("题目不存在");
        return Result.success("题目已删除", null);
    }

    @GetMapping("/error-book")
    public Result<List<Map<String, Object>>> listErrorBook(@RequestParam(required = false) Long docId,
                                                           @RequestParam(required = false) Long subjectId) {
        if (subjectId != null) {
            return Result.success(quizService.getErrorBookBySubject(subjectId));
        }
        if (docId == null) throw new IllegalArgumentException("docId/subjectId 至少提供一个");
        documentService.verifyOwnership(docId);
        return Result.success(quizService.getErrorBook(docId));
    }

    @GetMapping("/weakness")
    public Result<List<Map<String, Object>>> listWeakness(@RequestParam(required = false) Long docId,
                                                          @RequestParam(required = false) Long subjectId) {
        if (subjectId != null) {
            return Result.success(quizService.getWeaknessBySubject(subjectId));
        }
        if (docId == null) throw new IllegalArgumentException("docId/subjectId 至少提供一个");
        documentService.verifyOwnership(docId);
        return Result.success(quizService.getWeakness(docId));
    }

    @GetMapping("/mastered")
    public Result<List<Long>> listMastered(@RequestParam Long docId) {
        documentService.verifyOwnership(docId);
        return Result.success(quizService.listMasteredQuizIds(docId));
    }

    @PutMapping("/{id}/master")
    public Result<Void> markMastered(@PathVariable Long id) {
        quizService.markMastered(id);
        return Result.success(null);
    }

    @DeleteMapping("/{id}/master")
    public Result<Void> unmarkMastered(@PathVariable Long id) {
        quizService.unmarkMastered(id);
        return Result.success(null);
    }

    @PostMapping("/{id}/report")
    public Result<Void> reportIssue(@PathVariable Long id, @Valid @RequestBody ReportQuizIssueRequest req) {
        quizService.reportQuizIssue(id, req.getReason().trim());
        return Result.success("已提交存疑,建议对照原文核实后处理", null);
    }

    @PutMapping("/{id}/verify")
    public Result<Void> verify(@PathVariable Long id, @Valid @RequestBody VerifyQuizRequest req) {
        quizService.setVerifyStatus(id, req.getStatus(), req.getNote());
        return Result.success("核验状态已更新", null);
    }
}
