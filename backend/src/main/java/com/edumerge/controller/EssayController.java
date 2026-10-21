package com.edumerge.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.ai.AiEssayGraderGenerator;
import com.edumerge.ai.EssayFeedback;
import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.common.result.Result;
import com.edumerge.dto.EssayGradeRequest;
import com.edumerge.dto.EssayGradeResponse;
import com.edumerge.dto.EssayQuestionResponse;
import com.edumerge.dto.GenerateRequest;
import com.edumerge.entity.Document;
import com.edumerge.entity.EssaySubmission;
import com.edumerge.mapper.DocumentMapper;
import com.edumerge.mapper.EssaySubmissionMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 主观题批改接口 — 命题生成 + 批改 + 历史查询
 */
@Slf4j
@RestController
@RequestMapping("/essays")
public class EssayController {

    private final AiEssayGraderGenerator essayGraderGenerator;
    private final DocumentService documentService;
    private final SessionService sessionService;
    private final EssaySubmissionMapper essaySubmissionMapper;
    private final DocumentMapper documentMapper;
    private final ObjectMapper objectMapper;

    @Autowired
    public EssayController(AiEssayGraderGenerator essayGraderGenerator,
                           DocumentService documentService,
                           SessionService sessionService,
                           EssaySubmissionMapper essaySubmissionMapper,
                           DocumentMapper documentMapper,
                           ObjectMapper objectMapper) {
        this.essayGraderGenerator = essayGraderGenerator;
        this.documentService = documentService;
        this.sessionService = sessionService;
        this.essaySubmissionMapper = essaySubmissionMapper;
        this.documentMapper = documentMapper;
        this.objectMapper = objectMapper;
    }

    /** AI 生成主观题题目 */
    @PostMapping("/generate-question")
    public Result<EssayQuestionResponse> generateQuestion(@RequestBody GenerateRequest body) {
        if (body.getDocId() == null || body.getDocId().isBlank()) {
            throw new IllegalArgumentException("docId 不能为空");
        }
        Long docId = Long.parseLong(body.getDocId());
        documentService.verifyOwnership(docId);

        // 解析 docUuid (优先用请求中的，否则从数据库查)
        String docUuid = body.getDocUuid();
        if (docUuid == null || docUuid.isBlank()) {
            Document doc = documentMapper.selectById(docId);
            if (doc == null) throw new IllegalArgumentException("文档不存在: " + docId);
            docUuid = doc.getDocumentId();
        }

        Integer startChunk = body.getStartChunk() != null ? Integer.parseInt(body.getStartChunk()) : null;
        Integer endChunk = body.getEndChunk() != null ? Integer.parseInt(body.getEndChunk()) : null;

        Map<String, String> result = essayGraderGenerator.generateQuestion(
                docId, docUuid, body.getSectionContext(), startChunk, endChunk);
        if (result == null) {
            // 检索阶段就空了 = 模型一次没调用，抛前置失败让全局处理器退还预扣额度
            throw new PreconditionFailedException(
                    "未检索到文档内容，请确认文档已完成解析");
        }

        EssayQuestionResponse resp = new EssayQuestionResponse();
        resp.setQuestion(result.get("question"));
        resp.setSourceSegment(result.get("sourceSegment"));
        return Result.success("题目生成成功", resp);
    }

    /** 提交作答进行批改 */
    @PostMapping("/grade")
    public Result<EssayGradeResponse> grade(@Valid @RequestBody EssayGradeRequest req) {
        Long docId = req.getDocId();
        String docUuid = req.getDocUuid();

        // sessionId 优先: 解析为 docId + docUuid
        if (req.getSessionId() != null && !req.getSessionId().isBlank()) {
            try {
                Long sid = Long.parseLong(req.getSessionId());
                docId = sessionService.resolveDocId(sid);
                docUuid = sessionService.resolveDocUuid(sid);
            } catch (Exception e) {
                throw new IllegalArgumentException("会话无效: " + e.getMessage());
            }
        }

        if (docId == null) throw new IllegalArgumentException("docId 或 sessionId 不能为空");

        // 解析 docUuid
        if (docUuid == null || docUuid.isBlank()) {
            Document doc = documentMapper.selectById(docId);
            if (doc == null) throw new IllegalArgumentException("文档不存在: " + docId);
            docUuid = doc.getDocumentId();
        }

        documentService.verifyOwnership(docId);
        Long userId = SecurityUtils.getCurrentUserId();

        EssaySubmission submission = essayGraderGenerator.grade(
                docId, userId, docUuid, req.getQuestion(), req.getAnswer(),
                req.getSectionContext(), req.getStartChunk(), req.getEndChunk());
        if (submission == null) {
            // 检索阶段就空了 = 模型一次没调用，抛前置失败让全局处理器退还预扣额度
            throw new PreconditionFailedException(
                    "未检索到文档内容，请确认文档已完成解析");
        }

        return Result.success("批改完成", toGradeResponse(submission));
    }

    /** 查询批改历史 */
    @GetMapping
    public Result<List<EssayGradeResponse>> list(@RequestParam Long docId) {
        documentService.verifyOwnership(docId);
        Long userId = SecurityUtils.getCurrentUserId();

        List<EssaySubmission> submissions = essaySubmissionMapper.selectList(
                new LambdaQueryWrapper<EssaySubmission>()
                        .eq(EssaySubmission::getUserId, userId)
                        .eq(EssaySubmission::getDocId, docId)
                        .orderByDesc(EssaySubmission::getCreatedAt)
                        .last("LIMIT 50"));

        List<EssayGradeResponse> result = new ArrayList<>();
        for (EssaySubmission s : submissions) {
            EssayGradeResponse resp = toGradeResponse(s);
            // 列表模式下截断作答至 2000 字
            if (resp.getAnswer() != null && resp.getAnswer().length() > 2000) {
                resp.setAnswer(resp.getAnswer().substring(0, 2000) + "...");
            }
            result.add(resp);
        }
        return Result.success(result);
    }

    /** 删除批改记录 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        EssaySubmission submission = essaySubmissionMapper.selectById(id);
        if (submission == null) return Result.fail("记录不存在");
        if (!submission.getUserId().equals(SecurityUtils.getCurrentUserId())) {
            return Result.fail("无权操作此记录");
        }
        essaySubmissionMapper.deleteById(id);
        return Result.success("已删除", null);
    }

    /** EssaySubmission → EssayGradeResponse 内联映射 */
    private EssayGradeResponse toGradeResponse(EssaySubmission s) {
        EssayGradeResponse resp = new EssayGradeResponse();
        resp.setId(s.getId());
        resp.setDocId(s.getDocId());
        resp.setQuestion(s.getQuestion());
        resp.setAnswer(s.getAnswer());
        resp.setScore(s.getScore());
        resp.setSourceSegment(s.getSourceSegment());
        resp.setSectionId(s.getSectionId());
        resp.setCreatedAt(s.getCreatedAt());

        // 反序列化 feedbackJson 到 EssayFeedback
        if (s.getFeedbackJson() != null && !s.getFeedbackJson().isBlank()) {
            try {
                EssayFeedback feedback = objectMapper.readValue(s.getFeedbackJson(), EssayFeedback.class);
                resp.setFeedback(feedback);
            } catch (Exception e) {
                log.warn("解析批改反馈 JSON 失败: id={}", s.getId(), e);
            }
        }
        return resp;
    }
}
