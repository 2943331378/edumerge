package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.StudyPlanGenerateRequest;
import com.edumerge.dto.StudyPlanItemResponse;
import com.edumerge.dto.StudyPlanResponse;
import com.edumerge.dto.UpdateStudyPlanItemRequest;
import com.edumerge.entity.StudyPlanItem;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.StudyPlanService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学习计划接口 — 业务逻辑委托给 StudyPlanService
 */
@Slf4j
@RestController
@RequestMapping("/study-plan")
public class StudyPlanController {

    private final StudyPlanService studyPlanService;

    @Autowired
    public StudyPlanController(StudyPlanService studyPlanService) {
        this.studyPlanService = studyPlanService;
    }

    /**
     * 生成学习计划
     */
    @PostMapping("/generate")
    public Result<StudyPlanResponse> generate(
            @RequestBody(required = false) StudyPlanGenerateRequest req) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (req == null) {
            req = new StudyPlanGenerateRequest();
        }
        // 默认值
        if (req.getDailyMinutes() == null) req.setDailyMinutes(60);
        if (req.getDays() == null) req.setDays(7);
        // 异常（含前置失败的 PreconditionFailedException）统一交给 GlobalExceptionHandler，
        // 它会退还本次预扣——控制器里绝不能再 catch 后转 Result.fail（会绕过退费链路）
        StudyPlanResponse plan = studyPlanService.generate(req);
        return Result.success("学习计划已生成", plan);
    }

    /**
     * 获取当前学习计划
     */
    @GetMapping
    public Result<StudyPlanResponse> getCurrent() {
        Long userId = SecurityUtils.getCurrentUserId();
        StudyPlanResponse plan = studyPlanService.getCurrent(userId);
        return Result.success(plan);
    }

    /**
     * 更新任务状态
     */
    @PutMapping("/items/{id}")
    public Result<StudyPlanItemResponse> updateItemStatus(
            @PathVariable Long id,
            @Valid @RequestBody UpdateStudyPlanItemRequest req) {
        Long userId = SecurityUtils.getCurrentUserId();
        StudyPlanItem item = studyPlanService.updateItemStatus(id, userId, req.getStatus());

        StudyPlanItemResponse resp = new StudyPlanItemResponse();
        resp.setId(item.getId());
        resp.setDayIndex(item.getDayIndex());
        resp.setSortOrder(item.getSortOrder());
        resp.setDocId(item.getDocId());
        resp.setConceptName(item.getConceptName());
        resp.setActivityType(item.getActivityType());
        resp.setTitle(item.getTitle());
        resp.setEstimatedMinutes(item.getEstimatedMinutes());
        resp.setStatus(item.getStatus());
        resp.setCompletedAt(item.getCompletedAt());
        return Result.success("任务状态已更新", resp);
    }

    /**
     * 删除学习计划
     */
    @DeleteMapping
    public Result<Void> delete() {
        Long userId = SecurityUtils.getCurrentUserId();
        studyPlanService.delete(userId);
        return Result.success("学习计划已删除", null);
    }
}
