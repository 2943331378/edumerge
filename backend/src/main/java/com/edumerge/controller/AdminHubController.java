package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.dto.HubReviewRequest;
import com.edumerge.service.HubService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 资料广场管理员审核接口（/admin/** 已由 SecurityConfig hasRole("ADMIN") 保护）
 */
@Slf4j
@RestController
@RequestMapping("/admin/hub")
public class AdminHubController {

    private final HubService hubService;

    @Autowired
    public AdminHubController(HubService hubService) {
        this.hubService = hubService;
    }

    @GetMapping("/pending")
    public Result<List<DocumentResponse>> pending() {
        return Result.success(hubService.listPending());
    }

    @PostMapping("/{docId}/review")
    public Result<Void> review(@PathVariable Long docId, @RequestBody HubReviewRequest req) {
        boolean approve = Boolean.TRUE.equals(req.getApprove());
        String reason = req.getReason();
        boolean official = Boolean.TRUE.equals(req.getOfficial());
        hubService.review(docId, approve, reason, official);
        return Result.success(approve ? "已通过审核" : "已拒绝", null);
    }
}
