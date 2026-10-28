package com.edumerge.controller;

import com.edumerge.ai.tutor.PendingActionStore;
import com.edumerge.ai.tutor.ToolRegistry;
import com.edumerge.ai.tutor.TutorRuntime;
import com.edumerge.config.SecurityConfig;
import com.edumerge.security.AuthCookieService;
import com.edumerge.security.JwtAuthFilter;
import com.edumerge.security.JwtUtils;
import com.edumerge.security.TokenBlacklistService;
import com.edumerge.service.DocumentService;
import com.edumerge.service.FlashcardService;
import com.edumerge.service.QuizService;
import com.edumerge.service.SessionService;
import com.edumerge.service.SubjectService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 聊天文档访问的授权基线（T0.2）—— 四条定位路径必须满足一致的资源归属约束：
 * <ul>
 *   <li>数值 docId：DocumentService.verifyOwnership（既有）</li>
 *   <li>sessionId：SessionService.resolveDocUuid 内部校验（既有）</li>
 *   <li>subjectId：SubjectService.verifyOwnership（既有）</li>
 *   <li>documentId UUID 直传：<b>修复前缺失</b>（T1.3 补齐，本类先行红）</li>
 * </ul>
 * 刻意用 WebMvc 切片 + 真实 SecurityConfig/JwtAuthFilter，只 mock 业务 Service
 * 与 Redis 黑名单，与 {@link AdminLectureQuotaSecurityTest} 同一模式。
 */
@WebMvcTest(controllers = TutorChatController.class)
@ContextConfiguration(classes = {
        TutorChatController.class,
        com.edumerge.common.exception.GlobalExceptionHandler.class,
        SecurityConfig.class,
        JwtAuthFilter.class,
        JwtUtils.class,
        AuthCookieService.class,
        TutorChatControllerSecurityTest.DirectExecutorConfig.class
})
class TutorChatControllerSecurityTest {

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
    /** 模拟「查无此文档」：真实 verifyOwnershipByUuid 对不存在 UUID 同样抛 403（不区分存在与越权） */
    private static final String MISSING_UUID = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa01";
    private static final String FOREIGN_UUID = "ffffffffffffffffffffffffffffff01";
    /** 本人第二份文档（学科范围多文档场景） */
    private static final String SECOND_UUID = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbb02";

    private void uuidIsForbiddenFor(String uuid) {
        // mock 服务层契约：他人/不存在的 UUID → 403（与 DocumentService 真实语义一致）
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnershipByUuid(uuid);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private JwtUtils jwtUtils;

    @MockBean private TutorRuntime tutorRuntime;
    @MockBean private SessionService sessionService;
    @MockBean private DocumentService documentService;
    @MockBean private PendingActionStore pendingActionStore;
    @MockBean private ToolRegistry toolRegistry;
    @MockBean private QuizService quizService;
    @MockBean private FlashcardService flashcardService;
    @MockBean private SubjectService subjectService;
    @MockBean private TokenBlacklistService tokenBlacklistService;

    private MockHttpServletRequestBuilder stream(String bodyJson) {
        return post("/chat/v2/stream")
                .header("Authorization", "Bearer " + jwtUtils.generateToken(7L, "alice", "USER"))
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content(bodyJson);
    }

    // ===== 既有防线（修复前即绿，防止回归） =====

    @Test
    void numericDocIdPathRejectsForeignDocuments() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(11L);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"docId\":\"11\"}"))
                // SSE 端点 accept=text/event-stream，异常响应不做 JSON 协商，屏障即 403 状态码
                .andExpect(status().isForbidden());
    }

    @Test
    void sessionIdPathRejectsForeignSessions() throws Exception {
        // SessionService.resolveDocUuid 内部校验会话归属后抛 403
        org.mockito.Mockito.when(sessionService.resolveDocUuid(99L))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此会话"));
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"sessionId\":\"99\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void subjectIdPathRejectsForeignSubjects() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问该学科"))
                .when(subjectService).verifyOwnership(5L);
        mockMvc.perform(stream("{\"message\":\"总结一下\",\"subjectId\":\"5\"}"))
                .andExpect(status().isForbidden());
    }

    // ===== T1.3 修复目标（基线阶段为红：documentId UUID 直传缺少归属校验） =====

    @Test
    void directDocumentIdPathRejectsForeignDocuments() throws Exception {
        uuidIsForbiddenFor(FOREIGN_UUID);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void directDocumentIdPathRejectsUnknownDocuments() throws Exception {
        uuidIsForbiddenFor(MISSING_UUID);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"documentId\":\"" + MISSING_UUID + "\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void conflictingFieldsCannotBypassDocumentIdCheck() throws Exception {
        // docId 本人合法（不打桩即通过）+ documentId 他人 UUID：仍必须被 UUID 归属校验拦截
        uuidIsForbiddenFor(FOREIGN_UUID);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"docId\":\"10\",\"documentId\":\"" + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
    }

    // ===== 合法路径（授权通过后进入流式处理） =====

    @Test
    void ownDocumentIdEntersStreamingPipeline() throws Exception {
        // 合法 UUID 不打桩（mock 默认通过=归属校验通过），并断言校验确被调用（防静默绕过）
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.Mockito.verify(documentService).verifyOwnershipByUuid(OWN_UUID);
    }

    @Test
    void ownSessionResolutionStillWorksWithoutDocumentIdCheckDuplication() throws Exception {
        org.mockito.Mockito.when(sessionService.resolveDocUuid(12L)).thenReturn(OWN_UUID);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"sessionId\":\"12\"}"))
                .andExpect(request().asyncStarted());
    }

    @Test
    void verifyOnlyRunsOncePerRequest() throws Exception {
        org.mockito.Mockito.when(sessionService.resolveDocUuid(12L)).thenReturn(OWN_UUID);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"sessionId\":\"12\",\"documentId\":\"" + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        // session 路径已由 resolveDocUuid 校验归属，不得对同一 UUID 重复查询校验
        org.mockito.Mockito.verify(documentService, org.mockito.Mockito.never())
                .verifyOwnership(any());
    }

    // ===== 缺口 C：无有效检索范围的请求必须同步拒绝，不得进入全库检索 =====

    @Test
    void missingAllLocatorFieldsIsRejectedWithoutRetrieval() throws Exception {
        mockMvc.perform(stream("{\"message\":\"管理员文档里写了什么\"}"))
                .andExpect(status().isBadRequest());
        // 拒绝发生在异步检索启动之前：不触发任何运行时处理（也就不可能发出 sources 帧）
        org.mockito.Mockito.verifyNoInteractions(tutorRuntime);
    }

    @Test
    void blankLocatorValuesAreRejectedLikeMissingOnes() throws Exception {
        mockMvc.perform(stream("{\"message\":\"测试\",\"documentId\":\"\",\"sessionId\":\"\"}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(tutorRuntime);
    }

    @Test
    void invalidSessionIdAloneIsRejectedInsteadOfFallingBackToGlobal() throws Exception {
        // sessionId 非数字（NumberFormatException 被吞）且无其他定位字段 → 同样拒绝，
        // 不回退成无范围检索
        mockMvc.perform(stream("{\"message\":\"测试\",\"sessionId\":\"not-a-number\"}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(tutorRuntime);
    }

    @Test
    void ownSubjectScopeStillStreamsWhenDocumentIdMissing() throws Exception {
        // 学科范围合法时无需 documentId：合法行为保持
        org.mockito.Mockito.when(subjectService.listDocumentUuids(3L)).thenReturn(java.util.List.of(OWN_UUID));
        org.mockito.Mockito.when(subjectService.verifyOwnership(3L)).thenReturn(null);
        mockMvc.perform(stream("{\"message\":\"总结一下\",\"subjectId\":\"3\"}"))
                .andExpect(request().asyncStarted());
    }

    // ===== 组合语义锁定（第四轮安全验证）：按 /chat/v2/stream 实际解析顺序断言，不凭猜测 =====
    // 解析顺序：① docId(Long) 归属校验 ② sessionId 解析（覆盖 documentId，只吞 NFE）
    // ③ 非session来源的 documentId 归属校验 ④ subjectId 归属校验 ⑤ 空范围 400

    @Test
    void sessionResolutionOverridesForeignDocumentIdParamWithSessionScope() throws Exception {
        // sessionId 与 documentId 同传：session 覆盖 documentId。他人 documentId 若进入校验或
        // 检索路径，此处打桩的 403 会让请求失败——放行 + scope 断言证明被覆盖值未进入任何读取路径
        org.mockito.Mockito.when(sessionService.resolveDocUuid(12L)).thenReturn(OWN_UUID);
        uuidIsForbiddenFor(FOREIGN_UUID);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"sessionId\":\"12\",\"documentId\":\""
                + FOREIGN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.ArgumentCaptor<String> scope = org.mockito.ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(tutorRuntime).handle(any(), scope.capture(), any(), any(), any(), any(),
                any(), any(), any(), any(), any());
        org.junit.jupiter.api.Assertions.assertEquals(OWN_UUID, scope.getValue());
        org.mockito.Mockito.verify(tutorRuntime, org.mockito.Mockito.never()).handleSubject(any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void nonNumericSessionIdFallsBackToOwnDocumentId() throws Exception {
        // 非数字 sessionId：NFE 被吞，请求退回 documentId 直传路径（仍必须过归属校验）
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"sessionId\":\"not-a-number\",\"documentId\":\""
                + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.Mockito.verify(documentService).verifyOwnershipByUuid(OWN_UUID);
    }

    @Test
    void nonNumericSessionIdWithOnlyOwnNumericDocIdIsRejectedFailClosed() throws Exception {
        // 非数字 sessionId + 仅本人 docId：docId 只做归属校验，不构成检索范围（检索按 UUID），
        // 无 UUID 范围时 fail-closed 400，绝不回退全库
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"sessionId\":\"not-a-number\",\"docId\":\"10\"}"))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(tutorRuntime);
    }

    @Test
    void ownSubjectWithOwnDocumentIdPrefersSubjectScope() throws Exception {
        // subjectId 与 documentId 同传（均本人）：学科范围优先，检索/工具作用域=学科文档列表
        org.mockito.Mockito.when(subjectService.listDocumentUuids(3L))
                .thenReturn(java.util.List.of(OWN_UUID, SECOND_UUID));
        mockMvc.perform(stream("{\"message\":\"总结一下\",\"subjectId\":\"3\",\"documentId\":\""
                + OWN_UUID + "\"}"))
                .andExpect(request().asyncStarted());
        org.mockito.ArgumentCaptor<java.util.List> scope = org.mockito.ArgumentCaptor.forClass(java.util.List.class);
        org.mockito.Mockito.verify(tutorRuntime).handleSubject(any(), any(), scope.capture(), any(), any(), any(),
                any(), any(), any(), any(), any());
        org.junit.jupiter.api.Assertions.assertEquals(java.util.List.of(OWN_UUID, SECOND_UUID), scope.getValue());
        org.mockito.Mockito.verify(tutorRuntime, org.mockito.Mockito.never()).handle(any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void ownSubjectDoesNotBypassForeignDocumentIdCheck() throws Exception {
        // 学科合法不能豁免 documentId 归属校验：所有出现的定位字段都要过校验（fail-closed）
        org.mockito.Mockito.when(subjectService.listDocumentUuids(3L)).thenReturn(java.util.List.of(OWN_UUID));
        uuidIsForbiddenFor(FOREIGN_UUID);
        mockMvc.perform(stream("{\"message\":\"总结一下\",\"subjectId\":\"3\",\"documentId\":\""
                + FOREIGN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(tutorRuntime);
    }

    @Test
    void foreignNumericDocIdIsCheckedEvenWhenOwnDocumentIdProvided() throws Exception {
        // docId 与 documentId 冲突：他人 docId 位于解析链第一位，先于 documentId 被拦截
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问此文档"))
                .when(documentService).verifyOwnership(11L);
        mockMvc.perform(stream("{\"message\":\"什么是条件概率\",\"docId\":\"11\",\"documentId\":\""
                + OWN_UUID + "\"}"))
                .andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(tutorRuntime);
    }
}
