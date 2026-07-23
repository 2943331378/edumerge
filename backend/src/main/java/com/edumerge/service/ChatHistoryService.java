package com.edumerge.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.ChatHistory;
import com.edumerge.mapper.ChatHistoryMapper;
import com.edumerge.security.SecurityUtils;
import com.edumerge.service.ConversationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
public class ChatHistoryService {

    private final ChatHistoryMapper chatHistoryMapper;
    private final ConversationService conversationService;
    private final LearnerMemoryService learnerMemoryService;

    @Autowired
    public ChatHistoryService(ChatHistoryMapper chatHistoryMapper,
                               ConversationService conversationService,
                               LearnerMemoryService learnerMemoryService) {
        this.chatHistoryMapper = chatHistoryMapper;
        this.conversationService = conversationService;
        this.learnerMemoryService = learnerMemoryService;
    }

    /** 保存对话记录, 同时确保 conversation 会话存在 */
    @Transactional
    public ChatHistory save(String query, String response, int retrievedCount, String sessionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (sessionId != null && !sessionId.isBlank()) {
            // 首次对话时自动创建 conversation 记录
            String title = query.length() > 40 ? query.substring(0, 40) + "..." : query;
            conversationService.ensure(sessionId, userId, title, null, null);
        }
        ChatHistory history = ChatHistory.builder()
                .userId(userId)
                .sessionId(sessionId)
                .query(query)
                .response(response)
                .retrievedDocuments(retrievedCount)
                .deleted(0)
                .build();
        chatHistoryMapper.insert(history);
        return history;
    }

    /** 标记反馈 (含可选原因) */
    @Transactional
    public void markHelpful(Long id, int isHelpful, String reason) {
        ChatHistory record = chatHistoryMapper.selectById(id);
        if (record == null) return;
        if (!record.getUserId().equals(SecurityUtils.getCurrentUserId())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权操作此对话记录");
        }
        record.setIsHelpful(isHelpful);
        if (reason != null && !reason.isBlank()) {
            record.setFeedbackReason(reason.trim());
        }
        chatHistoryMapper.updateById(record);
        log.info("对话反馈已记录: id={}, isHelpful={}, reason={}", id, isHelpful, reason);

        // Phase 3: 负反馈 → learner_memory
        if (isHelpful == 0) {
            try {
                learnerMemoryService.onNegativeFeedback(record);
            } catch (Exception e) {
                log.warn("记忆写入失败 (negative feedback): {}", e.getMessage());
            }
        }
    }

    /** 按会话查询最近对话历史（含用户隔离） */
    @Transactional(readOnly = true)
    public List<ChatHistory> listBySession(String sessionId, Long userId, int limit) {
        return chatHistoryMapper.selectList(
                new LambdaQueryWrapper<ChatHistory>()
                        .eq(sessionId != null, ChatHistory::getSessionId, sessionId)
                        .eq(ChatHistory::getUserId, userId)
                        .orderByDesc(ChatHistory::getCreatedAt)
                        .last("LIMIT " + limit));
    }
}
