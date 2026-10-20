package com.edumerge.controller;

import com.edumerge.ai.AiDocumentGenerator;
import com.edumerge.common.result.Result;
import com.edumerge.dto.AiDocumentGenerateRequest;
import com.edumerge.dto.AiOutlineRequest;
import com.edumerge.dto.DtoMapper;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.entity.Document;
import com.edumerge.service.AiDocumentService;
import com.edumerge.service.DocumentService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AI 学习资料生成接口（P1 内容供给）。
 * 大纲确认交互复用幻灯片生成模式：先出大纲让用户编辑确认，再异步生成全文。
 */
@Slf4j
@RestController
@RequestMapping("/documents")
public class AiDocumentController {

    private final AiDocumentService aiDocumentService;
    private final DocumentService documentService;
    private final com.edumerge.quota.QuotaService quotaService;

    @Autowired
    public AiDocumentController(AiDocumentService aiDocumentService,
                                DocumentService documentService,
                                com.edumerge.quota.QuotaService quotaService) {
        this.aiDocumentService = aiDocumentService;
        this.documentService = documentService;
        this.quotaService = quotaService;
    }

    /** 主题 → 大纲（用户确认前可编辑） */
    @PostMapping("/ai-generate/outline")
    public Result<Map<String, Object>> outline(@Valid @RequestBody AiOutlineRequest req) {
        return Result.success("大纲已生成", aiDocumentService.generateOutline(req.getTopic().trim()));
    }

    /** 确认大纲 → 异步生成全文并进入处理管线 */
    @PostMapping("/ai-generate")
    public Result<Map<String, Object>> generate(@Valid @RequestBody AiDocumentGenerateRequest req) {
        List<AiDocumentGenerator.Section> sections = new ArrayList<>();
        for (AiDocumentGenerateRequest.Section s : req.getSections()) {
            if (s.getTitle() != null && !s.getTitle().isBlank()) {
                sections.add(new AiDocumentGenerator.Section(
                        s.getTitle().trim(),
                        s.getSummary() == null ? "" : s.getSummary().trim()));
            }
        }
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("sections 不能为空");
        }
        Long userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        // 配额已在 RateLimitFilter 按 DOC_GEN 权重统一扣减（402/40201），此处不再重复扣
        Map<String, Object> task = aiDocumentService.createGenerationTask(
                userId, req.getTopic().trim(), req.getTitle().trim(), req.getDescription(), sections);
        return Result.success("AI 生成任务已启动", task);
    }

    /** 生成进度轮询（占位文档 status: AI_GENERATING → UPLOADING → PROCESSING → COMPLETED/FAILED） */
    @GetMapping("/ai-generate/{docId}/status")
    public Result<DocumentResponse> status(@PathVariable Long docId) {
        documentService.verifyOwnership(docId);
        Document doc = documentService.getById(docId);
        return Result.success(DtoMapper.toResponse(doc));
    }

    /** 取消生成（删除占位文档，后台任务落盘前会检查并中止） */
    @PostMapping("/ai-generate/{docId}/cancel")
    public Result<Void> cancel(@PathVariable Long docId) {
        Long userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        aiDocumentService.cancel(userId, docId);
        return Result.success("已取消生成", null);
    }

    /** 今日额度（兼容旧路径；新代码用 GET /quota/me） */
    @GetMapping("/ai-generate/quota")
    public Result<Map<String, Object>> quota() {
        Long userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        com.edumerge.quota.QuotaResult q = quotaService.peek(userId);
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("used", q.used());
        data.put("limit", q.limit());
        data.put("remaining", q.remaining());
        data.put("resetAt", q.resetAt() == null ? null : q.resetAt().toString());
        return Result.success(data);
    }
}
