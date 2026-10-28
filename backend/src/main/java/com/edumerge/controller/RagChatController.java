package com.edumerge.controller;

import com.edumerge.ai.AiRagService;
import com.edumerge.common.result.Result;
import com.edumerge.dto.*;
import com.edumerge.entity.ChatHistory;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.ChatHistoryService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.SessionService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * RAG 对话接口 — AI 逻辑委托给 AiRagService, 持久化委托给 ChatHistoryService
 */
@Slf4j
@RestController
@RequestMapping("/rag")
public class RagChatController {

    private final AiRagService aiRagService;
    private final ChatHistoryService chatHistoryService;
    private final SessionService sessionService;
    private final DocumentService documentService;

    @Autowired
    public RagChatController(AiRagService aiRagService,
                             ChatHistoryService chatHistoryService,
                             SessionService sessionService,
                             DocumentService documentService) {
        this.aiRagService = aiRagService;
        this.chatHistoryService = chatHistoryService;
        this.sessionService = sessionService;
        this.documentService = documentService;
    }

    @PostMapping("/chat")
    public Result<Map<String, Object>> chat(@Valid @RequestBody ChatRequest req) {
        String documentId = req.getDocumentId();
        String sessionIdStr = req.getSessionId();

        // 解析 docId
        Long docId = null;
        if (req.getDocId() != null && !req.getDocId().isBlank()) {
            try { docId = Long.parseLong(req.getDocId()); } catch (NumberFormatException ignored) {}
        }
        if (docId != null) {
            // 直接传入 docId 时，校验文档归属
            documentService.verifyOwnership(docId);
        }

        // sessionId 优先: 解析为 documentUuid（resolveDocUuid 内部已有所有权校验）。
        // 只吞格式错误，授权异常（403）必须抛出——此前 catch(Exception) 会吞掉越权拒绝
        boolean resolvedFromSession = false;
        if (sessionIdStr != null && !sessionIdStr.isBlank()) {
            try {
                documentId = sessionService.resolveDocUuid(Long.parseLong(sessionIdStr));
                resolvedFromSession = true;
            } catch (NumberFormatException e) {
                log.warn("sessionId 格式非法: {}", sessionIdStr);
            }
        }
        // UUID 直传路径归属校验（与 /chat/v2/stream 同一安全语义）
        if (!resolvedFromSession && documentId != null && !documentId.isBlank()) {
            documentService.verifyOwnershipByUuid(documentId);
        }
        // 范围检查：无有效定位字段时同步拒绝，杜绝全库检索回退（缺口 C 同源）
        if (documentId == null || documentId.isBlank()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "请先选择文档后再开始对话");
        }

        log.info("RAG 对话请求: msgLen={}, documentId='{}'", req.getMessage().length(), documentId);

        AiRagService.AiRagResult result = aiRagService.chat(req.getMessage(), documentId, sessionIdStr, docId, req.getActivityType(), req.getContextHint());

        if (result.isSuccess()) {
            return Result.success("RAG 回答生成成功", Map.of(
                    "answer", result.getAnswer(),
                    "sources", result.getSources()
            ));
        } else {
            return Result.fail(result.getMessage());
        }
    }

    @GetMapping("/history")
    public Result<List<ChatHistoryResponse>> history(@RequestParam(required = false) String sessionId) {
        return Result.success(DtoMapper.toChatHistoryResponseList(
                chatHistoryService.listBySession(sessionId, SecurityUtils.getCurrentUserId(), 100)));
    }

    @PutMapping("/history/{id}/feedback")
    public Result<Void> feedback(@PathVariable Long id, @Valid @RequestBody FeedbackRequest req) {
        chatHistoryService.markHelpful(id, req.getIsHelpful(), req.getReason());
        return Result.success("感谢反馈", null);
    }
}
