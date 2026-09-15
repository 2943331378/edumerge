package com.edumerge.controller;

import com.edumerge.ai.AiDocumentGenerator;
import com.edumerge.common.result.Result;
import com.edumerge.dto.DtoMapper;
import com.edumerge.dto.DocumentResponse;
import com.edumerge.entity.Document;
import com.edumerge.service.AiDocumentService;
import com.edumerge.service.DocumentService;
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

    @Autowired
    public AiDocumentController(AiDocumentService aiDocumentService, DocumentService documentService) {
        this.aiDocumentService = aiDocumentService;
        this.documentService = documentService;
    }

    /** 主题 → 大纲（用户确认前可编辑） */
    @PostMapping("/ai-generate/outline")
    public Result<Map<String, Object>> outline(@RequestBody Map<String, String> body) {
        String topic = body.get("topic");
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("topic 不能为空");
        }
        return Result.success("大纲已生成", aiDocumentService.generateOutline(topic.trim()));
    }

    /** 确认大纲 → 异步生成全文并进入处理管线 */
    @PostMapping("/ai-generate")
    public Result<Map<String, Object>> generate(@RequestBody Map<String, Object> body) {
        String topic = str(body.get("topic"));
        String title = str(body.get("title"));
        String description = str(body.get("description"));
        if (topic == null || title == null) {
            throw new IllegalArgumentException("topic/title 不能为空");
        }
        Object sectionsObj = body.get("sections");
        if (!(sectionsObj instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("sections 不能为空");
        }
        List<AiDocumentGenerator.Section> sections = new ArrayList<>();
        for (Object o : list) {
            if (o instanceof Map<?, ?> s) {
                Object t = s.get("title");
                if (t != null && !t.toString().isBlank()) {
                    sections.add(new AiDocumentGenerator.Section(
                            t.toString().trim(),
                            s.get("summary") == null ? "" : s.get("summary").toString().trim()));
                }
            }
        }
        if (sections.isEmpty()) {
            throw new IllegalArgumentException("sections 不能为空");
        }
        Long userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        // 每日配额（按用户，Redis 原子计数）
        aiDocumentService.consumeQuota(userId);
        Map<String, Object> task = aiDocumentService.createGenerationTask(
                userId, topic.trim(), title.trim(), description, sections);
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

    /** 今日剩余配额 */
    @GetMapping("/ai-generate/quota")
    public Result<Map<String, Object>> quota() {
        Long userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        int used = aiDocumentService.quotaUsed(userId);
        int limit = aiDocumentService.quotaLimit();
        return Result.success(Map.of("used", used, "limit", limit, "remaining", Math.max(limit - used, 0)));
    }

    private String str(Object o) {
        return o == null ? null : o.toString().trim();
    }
}
