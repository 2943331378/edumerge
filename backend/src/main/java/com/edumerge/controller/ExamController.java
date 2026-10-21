package com.edumerge.controller;

import com.edumerge.common.exception.PreconditionFailedException;
import com.edumerge.common.result.Result;
import com.edumerge.dto.ChapterGenerateRequest;
import com.edumerge.dto.SectionCoverageResponse;
import com.edumerge.dto.StudyProfileRequest;
import com.edumerge.enums.ExamTrack;
import com.edumerge.security.SecurityUtils;
import com.edumerge.entity.DocumentOutline;
import com.edumerge.service.ChapterGenerateService;
import com.edumerge.service.DocumentOutlineService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SectionCoverageService;
import com.edumerge.service.StudyProfileService;
import com.edumerge.service.TodayTaskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 应试模式 API — Phase 1 核心端点
 * 基路径 /exam：此前空 @RequestMapping 占用根命名空间（/documents/** 与 DocumentController
 * 语义重叠），现统一收拢到 /exam 之下（/exam/documents/{docId}/...、/exam/today）。
 */
@Slf4j
@RestController
@RequestMapping("/exam")
@RequiredArgsConstructor
public class ExamController {

    private final DocumentService documentService;
    private final StudyProfileService studyProfileService;
    private final SectionCoverageService sectionCoverageService;
    private final ChapterGenerateService chapterGenerateService;
    private final DocumentOutlineService outlineService;
    private final TodayTaskService todayTaskService;

    // ===== 学习档案 (study-profile) =====

    @GetMapping("/documents/{docId}/study-profile")
    public Result<Map<String, Object>> getProfile(@PathVariable Long docId) {
        documentService.verifyOwnership(docId);
        return Result.success(studyProfileService.getProfile(docId));
    }

    @PutMapping("/documents/{docId}/study-profile")
    public Result<Void> updateProfile(@PathVariable Long docId,
                                       @RequestBody StudyProfileRequest req) {
        documentService.verifyOwnership(docId);
        studyProfileService.updateProfile(docId, req);
        return Result.success("学习档案已更新", null);
    }

    // ===== 章节覆盖 (sections) =====

    @GetMapping("/documents/{docId}/sections")
    public Result<SectionCoverageResponse> getSections(@PathVariable Long docId) {
        documentService.verifyOwnership(docId);
        return Result.success(sectionCoverageService.getSections(docId));
    }

    /** 从已有大纲回填 section_coverage — 适用于已有大纲但缺少覆盖数据的文档 */
    @PostMapping("/documents/{docId}/sections/init")
    public Result<Integer> initSectionsFromOutline(@PathVariable Long docId) {
        documentService.verifyOwnership(docId);
        DocumentOutline outline = outlineService.getByDocId(docId);
        if (outline == null || outline.getOutlineJson() == null) {
            // 该端点不调用模型却被计费（正则按 /exam/documents 前缀命中），
            // 前置失败必须退费——否则"章节点一下就被扣一次"是最容易被用户发现的扣费 bug
            throw new PreconditionFailedException("文档尚无大纲，请先生成大纲");
        }
        Long userId = SecurityUtils.getCurrentUserId();
        int count = sectionCoverageService.initFromOutline(docId, userId, outline.getOutlineJson());
        return Result.success("已初始化 " + count + " 个章节覆盖", count);
    }

    @PostMapping("/documents/{docId}/sections/{sectionId}/generate")
    public Result<Map<String, Object>> generateChapter(
            @PathVariable Long docId,
            @PathVariable String sectionId,
            @RequestBody ChapterGenerateRequest req) {
        documentService.verifyOwnership(docId);

        // 输入校验
        // 下面这些校验都在调用模型之前：抛前置失败，由全局处理器退还 EXAM_GEN 预扣
        if (sectionId == null || sectionId.isBlank()) {
            throw new PreconditionFailedException("sectionId 不能为空");
        }
        if (req.getTargetQuizCount() != null && (req.getTargetQuizCount() < 1 || req.getTargetQuizCount() > 50)) {
            throw new PreconditionFailedException("targetQuizCount 超出范围 [1, 50]");
        }
        if (req.getTargetCardCount() != null && (req.getTargetCardCount() < 1 || req.getTargetCardCount() > 60)) {
            throw new PreconditionFailedException("targetCardCount 超出范围 [1, 60]");
        }
        if (req.getExamTrack() != null && ExamTrack.from(req.getExamTrack()) == null) {
            throw new PreconditionFailedException("不支持的考试赛道: " + req.getExamTrack());
        }

        Long userId = SecurityUtils.getCurrentUserId();
        Map<String, Object> result = chapterGenerateService.generate(docId, userId, sectionId, req);
        if (result.containsKey("error")) {
            return Result.error((String) result.get("error"));
        }
        return Result.success("章节生成完成", result);
    }

    // ===== 今日任务 =====

    @GetMapping("/today")
    public Result<Map<String, Object>> getTodayTasks(
            @RequestParam(required = false) Long docId) {
        if (docId != null) {
            documentService.verifyOwnership(docId);
        }
        return Result.success(todayTaskService.getTodayTasks(docId));
    }
}
