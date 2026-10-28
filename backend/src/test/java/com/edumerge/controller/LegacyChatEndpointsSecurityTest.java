package com.edumerge.controller;

import com.edumerge.ai.AiRagService;
import com.edumerge.common.exception.GlobalExceptionHandler;
import com.edumerge.config.SecurityConfig;
import com.edumerge.mapper.FlashcardMapper;
import com.edumerge.security.AuthCookieService;
import com.edumerge.security.JwtAuthFilter;
import com.edumerge.security.JwtUtils;
import com.edumerge.security.TokenBlacklistService;
import com.edumerge.service.ChatHistoryService;
import com.edumerge.service.DocumentOutlineService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.FlashcardService;
import com.edumerge.service.LearnerMemoryService;
import com.edumerge.service.QuizService;
import com.edumerge.service.SessionService;
import com.edumerge.service.SubjectService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 旧聊天端点（缺口 D，方案 B 修复保留）的安全回归：
 * <ul>
 *   <li>POST /chat/stream（LearningChatController）—— 项目文档（CHAT-TUTOR-OPTIMIZATION-PLAN.md:413）
 *       明示为兼容旧客户端保留，故修复而非下线；</li>
 *   <li>POST /rag/chat（RagChatController v1 同步）。</li>
 * </ul>
 * 三项修复与 /chat/v2/stream 同源：吞 403 修复、UUID 直传归属校验、空范围拒绝。
 */
@WebMvcTest(controllers = {LearningChatController.class, RagChatController.class})
@ContextConfiguration(classes = {
        LearningChatController.class,
        RagChatController.class,
        com.edumerge.common.exception.GlobalExceptionHandler.class,
        SecurityConfig.class,
        JwtAuthFilter.class,
        JwtUtils.class,
        AuthCookieService.class,
        LegacyChatEndpointsSecurityTest.DirectExecutorConfig.class
})
class LegacyChatEndpointsSecurityTest {

    /**
     * SSE 异步链路在测试中同步执行：任务在调用线程内直接 run，使
     * verify/verifyNoInteractions 与控制器派发之间不存在跨线程竞态。
     * 注意必须是真·同线程执行器——单线程池包一层 run(){r.run();} 的包装
     * 依旧是真异步（线程照常 start），CI 低核数机器上断言会随机输给时序。
     */
    @TestConfiguration
    static class DirectExecutorConfig {
        @Bean(name = "asyncExecutor")
        ExecutorService asyncExecutor() {
            return new AbstractExecutorService() {
                @Override public void execute(Runnable command) { command.run(); }
                @Override public void shutdown() { }
                @Override public java.util.List<Runnable> shutdownNow() { return java.util.List.of(); }
                @Override public boolean isShutdown() { return false; }
                @Override public boolean isTerminated() { return false; }
                @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
            };
        }
    }

    private static final String OWN_UUID = "2a61265544ed4ac6a89654080580ef76";
    private static final String FOREIGN_UUID = "ffffffffffffffffffffffffffffff01";
    /** 本人第二份文档（学科范围多文档场景） */
    private static final String SECOND_UUID = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbb02";

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtUtils jwtUtils;

    @MockBean private AiRagService aiRagService;
    @MockBean private SessionService sessionService;
    @MockBean private DocumentService documentService;
    @MockBean private QuizService quizService;
    @MockBean private DocumentOutlineService outlineService;
    @MockBean private FlashcardMapper flashcardMapper;
    @MockBean private LearnerMemoryService learnerMemoryService;
    @MockBean private SubjectService subjectService;
    @MockBean private ChatHistoryService chatHistoryService;
    @MockBean private FlashcardService flashcardService;
    @MockBean private TokenBlacklistService tokenBlacklistService;

    private MockHttpServletRequestBuilder postJson(String url, String bodyJson) {
        return post(url)
                .header("Authorization", "Bearer " + jwtUtils.generateToken(7L, "alice", "USER"))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                .content(bodyJson);
    }

    // ===== /chat/stream（LearningChatController） =====

    @Test
    void oldStreamRejectsForeignSessionIdInsteadOfSwallowing403() throws Exception {
        // 修复前：catch(Exception) 吞掉 resolveDocUuid 的 403，请求继续 → 200
        when(sessionService.resolveDocUuid(99L))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话"));
        mockMvc.perform(postJson("/chat/stream", "{\"message\":\"测试\",\"sessionId\":\"99\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void oldStreamRejectsForeignDocumentUuid() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        mockMvc.perform(postJson("/chat/stream", "{\"message\":\"测试\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void oldStreamRejectsMissingScopeWithoutRetrieval() throws Exception {
        mockMvc.perform(postJson("/chat/stream", "{\"message\":\"测试\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void oldStreamOwnDocumentStillStreams() throws Exception {
        mockMvc.perform(postJson("/chat/stream", "{\"message\":\"测试\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
    }

    // ===== /rag/chat（RagChatController v1 同步） =====

    @Test
    void v1SyncRejectsForeignSessionId() throws Exception {
        when(sessionService.resolveDocUuid(98L))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话"));
        mockMvc.perform(postJson("/rag/chat", "{\"message\":\"测试\",\"sessionId\":\"98\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void v1SyncRejectsForeignDocumentUuid() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        mockMvc.perform(postJson("/rag/chat", "{\"message\":\"测试\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void v1SyncRejectsMissingScopeWithoutRetrieval() throws Exception {
        mockMvc.perform(postJson("/rag/chat", "{\"message\":\"测试\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void v1SyncOwnDocumentStillAnswers() throws Exception {
        when(aiRagService.chat(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(OWN_UUID),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(AiRagService.AiRagResult.success("答案", java.util.Collections.emptyList()));
        mockMvc.perform(postJson("/rag/chat", "{\"message\":\"测试\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isOk());
    }

    // ===== /chat/stream 组合语义锁定（第四轮安全验证）：按 LearningChatController 实际解析顺序断言 =====
    // 解析顺序：① docId(Long) 归属校验 ② subjectId 归属校验 ③ sessionId 解析（覆盖 documentId，只吞 NFE）
    // ④ 非session来源 documentId 归属校验 ⑤ 空范围 400。拒绝用例同时断言检索服务零交互（无 sources 可能）。

    @Test
    void oldStreamSessionResolutionOverridesForeignDocumentId() throws Exception {
        // sessionId 与 documentId 同传：session 覆盖 documentId。他人 documentId 被打桩为 403——
        // 放行即证明被覆盖值未进入校验或检索路径，检索范围是 session 解析出的本人 UUID
        when(sessionService.resolveDocUuid(12L)).thenReturn(OWN_UUID);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"sessionId\":\"12\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.Mockito.verify(aiRagService).chatStream(any(), eq(OWN_UUID), any(), any(), any(), any(),
                any(), any(), any(), any());
        org.mockito.Mockito.verify(aiRagService, org.mockito.Mockito.never())
                .chatStreamForSubject(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void oldStreamForeignSessionWithOwnDocumentIdStillForbidden() throws Exception {
        // 他人 sessionId + 本人 documentId：resolveDocUuid 的 403 不被 NFE-only catch 吞掉
        when(sessionService.resolveDocUuid(99L))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话"));
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"sessionId\":\"99\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void oldStreamOwnNumericDocIdDoesNotAuthorizeForeignDocumentUuid() throws Exception {
        // 本人 docId 合法不能放行他人 documentId：UUID 校验独立生效
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"docId\":\"10\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void oldStreamNonNumericSessionIdFallsBackToOwnDocumentId() throws Exception {
        // 非数字 sessionId：NFE 被吞，退回 documentId 直传路径（仍过归属校验后进入检索）
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"sessionId\":\"not-a-number\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.Mockito.verify(documentService).verifyOwnershipByUuid(OWN_UUID);
        org.mockito.Mockito.verify(aiRagService).chatStream(any(), eq(OWN_UUID), any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    @Test
    void oldStreamNonNumericSessionIdWithOnlyNumericDocIdRejectedFailClosed() throws Exception {
        // 非数字 sessionId + 仅本人 docId：docId 只做归属校验不构成检索范围 → fail-closed 400
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"sessionId\":\"not-a-number\",\"docId\":\"10\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void oldStreamNonNumericSessionIdWithSubjectScopeStillStreams() throws Exception {
        // 非数字 sessionId + 本人 subjectId：sessionId 格式错误被忽略，学科范围照常放行
        when(subjectService.listDocumentUuids(3L)).thenReturn(java.util.List.of(OWN_UUID));
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"sessionId\":\"not-a-number\",\"subjectId\":\"3\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.Mockito.verify(aiRagService).chatStreamForSubject(any(), eq(java.util.List.of(OWN_UUID)),
                eq(3L), any(), any(), any(), any(), any(), any());
    }

    @Test
    void oldStreamOwnSubjectWithOwnDocumentIdPrefersSubjectScope() throws Exception {
        // subjectId 与 documentId 同传（均本人）：学科范围优先，单文档 chatStream 不被调用
        when(subjectService.listDocumentUuids(3L)).thenReturn(java.util.List.of(OWN_UUID, SECOND_UUID));
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"subjectId\":\"3\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.Mockito.verify(aiRagService).chatStreamForSubject(any(),
                eq(java.util.List.of(OWN_UUID, SECOND_UUID)), eq(3L), any(), any(), any(), any(), any(), any());
        org.mockito.Mockito.verify(aiRagService, org.mockito.Mockito.never())
                .chatStream(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void oldStreamOwnSubjectDoesNotBypassForeignDocumentIdCheck() throws Exception {
        // 学科合法不能豁免 documentId 归属校验
        when(subjectService.listDocumentUuids(3L)).thenReturn(java.util.List.of(OWN_UUID));
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"subjectId\":\"3\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void oldStreamBlankLocatorsRejectedLikeMissing() throws Exception {
        // 空白定位字段（空串/空格）与缺失同等对待：400，不进入检索
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"documentId\":\"\",\"sessionId\":\" \",\"docId\":\"\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void oldStreamForeignNumericDocIdCheckedEvenWithOwnDocumentId() throws Exception {
        // 他人 docId 位于解析链第一位，先于本人 documentId 被拦截
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(11L);
        mockMvc.perform(postJson("/chat/stream",
                "{\"message\":\"测试\",\"docId\":\"11\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    // ===== /rag/chat 组合语义锁定（该端点无 subjectId，仅 docId/documentId/sessionId） =====

    @Test
    void v1SyncSessionResolutionOverridesForeignDocumentId() throws Exception {
        // sessionId 覆盖他人 documentId：检索范围=session 解析的本人 UUID
        when(sessionService.resolveDocUuid(12L)).thenReturn(OWN_UUID);
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        when(aiRagService.chat(any(), eq(OWN_UUID), any(), any(), any(), any()))
                .thenReturn(AiRagService.AiRagResult.success("答案", java.util.Collections.emptyList()));
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"sessionId\":\"12\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(aiRagService).chat(any(), eq(OWN_UUID), eq("12"), any(), any(), any());
    }

    @Test
    void v1SyncForeignSessionWithOwnDocumentIdStillForbidden() throws Exception {
        when(sessionService.resolveDocUuid(98L))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话"));
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"sessionId\":\"98\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void v1SyncOwnNumericDocIdDoesNotAuthorizeForeignDocumentUuid() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(FOREIGN_UUID);
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"docId\":\"10\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void v1SyncNonNumericSessionIdFallsBackToOwnDocumentId() throws Exception {
        // 非数字 sessionId：退回 documentId 路径（归属校验 + 检索均以 documentId 为范围）
        when(aiRagService.chat(any(), eq(OWN_UUID), any(), any(), any(), any()))
                .thenReturn(AiRagService.AiRagResult.success("答案", java.util.Collections.emptyList()));
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"sessionId\":\"not-a-number\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(documentService).verifyOwnershipByUuid(OWN_UUID);
        org.mockito.Mockito.verify(aiRagService).chat(any(), eq(OWN_UUID), eq("not-a-number"), any(), any(), any());
    }

    @Test
    void v1SyncNonNumericSessionIdWithOnlyNumericDocIdRejectedFailClosed() throws Exception {
        // 非数字 sessionId + 仅本人 docId：docId 不构成检索范围 → 400
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"sessionId\":\"not-a-number\",\"docId\":\"10\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void v1SyncForeignNumericDocIdCheckedEvenWithOwnDocumentId() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(11L);
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"docId\":\"11\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void v1SyncBlankLocatorsRejectedLikeMissing() throws Exception {
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"documentId\":\"\",\"sessionId\":\"\",\"docId\":\"\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(aiRagService);
    }

    @Test
    void v1SyncOwnDocIdAndOwnDocumentIdCoexistWithDocumentScope() throws Exception {
        // 本人 docId 与本人 documentId 同传：docId 仅作为历史关联透传，检索范围仍是 documentId
        when(aiRagService.chat(any(), eq(OWN_UUID), any(), eq(10L), any(), any()))
                .thenReturn(AiRagService.AiRagResult.success("答案", java.util.Collections.emptyList()));
        mockMvc.perform(postJson("/rag/chat",
                "{\"message\":\"测试\",\"docId\":\"10\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(status().isOk());
        org.mockito.Mockito.verify(aiRagService).chat(any(), eq(OWN_UUID), any(), eq(10L), any(), any());
    }
}
