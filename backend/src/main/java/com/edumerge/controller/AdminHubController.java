package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.service.HubService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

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
    public Result<Void> review(@PathVariable Long docId, @RequestBody Map<String, Object> body) {
        boolean approve = Boolean.TRUE.equals(body.get("approve"));
        String reason = body.get("reason") == null ? null : body.get("reason").toString();
        boolean official = Boolean.TRUE.equals(body.get("official"));
        hubService.review(docId, approve, reason, official);
        return Result.success(approve ? "已通过审核" : "已拒绝", null);
    }
}
