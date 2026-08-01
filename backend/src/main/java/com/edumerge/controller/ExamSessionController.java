package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.CreateExamSessionRequest;
import com.edumerge.dto.ExamSessionResponse;
import com.edumerge.dto.SubmitExamRequest;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.ExamSimulatorService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 全真模考接口 — 组卷 + 判分 + 考后分析
 *
 * 注意: 与 ExamController(应试模式 Phase 1)是不同控制器,
 * 本控制器负责 /exam/sessions 系列端点, 命名错开会避免类名冲突
 */
@Slf4j
@RestController
@RequestMapping("/exam/sessions")
public class ExamSessionController {

    private final ExamSimulatorService examSimulatorService;

    @Autowired
    public ExamSessionController(ExamSimulatorService examSimulatorService) {
        this.examSimulatorService = examSimulatorService;
    }

    /** 创建模考会话 (组卷) */
    @PostMapping
    public Result<ExamSessionResponse> create(@RequestBody(required = false) @Valid CreateExamSessionRequest req) {
        CreateExamSessionRequest safe = req != null ? req : new CreateExamSessionRequest();
        return Result.success("模考已创建", examSimulatorService.create(SecurityUtils.getCurrentUserId(), safe));
    }

    /** 获取模考详情 (含题目) */
    @GetMapping("/{id}")
    public Result<ExamSessionResponse> getById(@PathVariable Long id) {
        return Result.success(examSimulatorService.getById(id, SecurityUtils.getCurrentUserId()));
    }

    /** 提交作答并生成考后报告 */
    @PostMapping("/{id}/submit")
    public Result<ExamSessionResponse> submit(@PathVariable Long id, @Valid @RequestBody SubmitExamRequest req) {
        return Result.success("交卷成功", examSimulatorService.submit(id, SecurityUtils.getCurrentUserId(), req));
    }

    /** 模考历史列表 (不含题目) */
    @GetMapping
    public Result<List<ExamSessionResponse>> listHistory(@RequestParam(defaultValue = "10") int limit) {
        return Result.success(examSimulatorService.listHistory(SecurityUtils.getCurrentUserId(), limit));
    }

    /** 删除模考记录 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        examSimulatorService.delete(id, SecurityUtils.getCurrentUserId());
        return Result.success("已删除", null);
    }
}
