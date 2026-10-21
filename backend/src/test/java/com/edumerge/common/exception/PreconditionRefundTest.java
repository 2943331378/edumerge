package com.edumerge.common.exception;

import com.edumerge.common.result.Result;
import com.edumerge.quota.QuotaService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 前置失败退费测试。
 *
 * <p>锁住的是用户能直接感知的一条账：没有资料时点「生成学习计划」，
 * 提示"请先上传文档"的同时，**额度不能变**。扣费发生在过滤器，
 * 校验失败在业务层，两者之间的缝隙就是这次要封住的漏账口。
 */
class PreconditionRefundTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final QuotaService quotaService = mock(QuotaService.class);

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void preconditionFailure_refundsChargedQuotaAndKeepsUserFacingMessage() {
        handler.quotaService = quotaService;

        ResponseEntity<Result<?>> resp = handler.handlePreconditionFailed(
                new PreconditionFailedException("请先上传并解析文档，才能生成学习计划"));

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals("请先上传并解析文档，才能生成学习计划", resp.getBody().getMessage());
        verify(quotaService, times(1)).refundCurrentRequest();
    }

    @Test
    void preconditionFailure_withoutQuotaService_stillReturnsBadRequest() {
        // 单测直接 new 的场景（quotaService 未注入）：不能因为拿不到服务就改变对外契约
        ResponseEntity<Result<?>> resp = handler.handlePreconditionFailed(
                new PreconditionFailedException("文档尚未处理完成"));

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        assertEquals("文档尚未处理完成", resp.getBody().getMessage());
    }

    @Test
    void parameterValidationFailure_refundsToo() {
        handler.quotaService = quotaService;

        handler.handleHttpMessageNotReadableException(
                new org.springframework.http.converter.HttpMessageNotReadableException(
                        "bad json", (org.springframework.http.HttpInputMessage) null));

        // 请求体都没解析出来，模型自然没跑，预扣必须退
        verify(quotaService, times(1)).refundCurrentRequest();
    }

    @Test
    void chargedKind_isTakenOnlyOnce() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        com.edumerge.quota.QuotaChargeContext.markCharged(request, com.edumerge.quota.QuotaKind.STUDY_PLAN_GEN);

        assertEquals(com.edumerge.quota.QuotaKind.STUDY_PLAN_GEN,
                com.edumerge.quota.QuotaChargeContext.takeChargedKind());
        // 取走即清：异常链路上抛时不会重复退
        assertNull(com.edumerge.quota.QuotaChargeContext.takeChargedKind());
    }
}
