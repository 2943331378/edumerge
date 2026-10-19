package com.edumerge.common.exception;

import com.edumerge.common.result.Result;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 5xx 对外文案边界测试 —— 断言异常原始消息绝不进入响应体，
 * 只留通用描述 + 可检索的错误编号。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void handleThrowable_doesNotLeakInternalMessage() {
        RuntimeException leaky = new RuntimeException(
                "INSERT INTO documents failed; path=/opt/edumerge/uploads/9f3.md; host=10.0.3.17:3306");

        ResponseEntity<Result<?>> resp = handler.handleThrowable(leaky);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, resp.getStatusCode());
        assertNotNull(resp.getBody());
        String message = resp.getBody().getMessage();
        assertFalse(message.contains("/opt/edumerge/uploads"), "响应体泄漏了磁盘路径: " + message);
        assertFalse(message.contains("INSERT INTO"), "响应体泄漏了 SQL: " + message);
        assertFalse(message.contains("10.0.3.17"), "响应体泄漏了内网地址: " + message);
        assertTrue(message.contains("错误编号"), "应给出可检索的错误编号: " + message);
    }

    @Test
    void handleThrowable_includesTraceIdForLogLookup() {
        MDC.put("traceId", "a1b2c3d4e5f6");

        ResponseEntity<Result<?>> resp = handler.handleThrowable(new RuntimeException("boom"));

        assertNotNull(resp.getBody());
        assertTrue(resp.getBody().getMessage().contains("a1b2c3d4e5f6"));
    }

    @Test
    void handleNullPointerException_doesNotLeakInternalMessage() {
        ResponseEntity<Result<?>> resp = handler.handleNullPointerException(
                new NullPointerException("docId is null at DocumentService.updateStatus"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertFalse(resp.getBody().getMessage().contains("DocumentService.updateStatus"));
    }

    @Test
    void handleBusinessException_keepsUserFacingMessage() {
        ResponseEntity<Result<?>> resp = handler.handleBusinessException(
                new BusinessException(4004, "文档不存在"));

        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals("文档不存在", resp.getBody().getMessage());
    }
}
