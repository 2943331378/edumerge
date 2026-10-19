package com.edumerge.ai;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/**
 * AI 调用重试与 JSON 模式测试。
 *
 * <p>锁住的语义：
 * <ul>
 *   <li>429/5xx/超时/空响应 → 指数退避重试；</li>
 *   <li>鉴权/参数/余额错误 → <b>不</b>重试（重试只会白烧 token）；</li>
 *   <li>熔断开 → 直接失败，不重试；</li>
 *   <li>供应商不接受 response_format → 自动回退普通调用，不能让生成整个失败。</li>
 * </ul>
 */
class AiGeneratorBaseRetryTest {

    /** 每个测试用独立熔断器，避免污染共享的 AI_CIRCUIT_BREAKER 状态 */
    static class TestGenerator extends AiGeneratorBase {
        final CircuitBreaker breaker = new CircuitBreaker("test", 5, 30_000);

        @Override
        protected CircuitBreaker breaker() {
            return breaker;
        }

        /** 连续失败到熔断阈值，让熔断器进入 OPEN */
        void openBreaker() {
            for (int i = 0; i < 5; i++) {
                try {
                    breaker.execute(() -> {
                        throw new IllegalStateException("upstream down");
                    });
                } catch (CircuitBreaker.CircuitBreakerOpenException | IllegalStateException ignored) {
                    // 前 5 次抛 IllegalStateException，之后抛 CircuitBreakerOpenException
                }
            }
        }

        ChatResponse call(ChatModel model, List<dev.langchain4j.data.message.ChatMessage> messages) {
            return chatContent(model, messages);
        }

        ChatResponse callJson(ChatModel model, List<dev.langchain4j.data.message.ChatMessage> messages) {
            return chatJson(model, messages);
        }
    }

    private TestGenerator generator;
    private ChatModel model;

    @BeforeEach
    void setUp() {
        generator = new TestGenerator();
        model = mock(ChatModel.class);
        ReflectionTestUtils.setField(generator, "aiRetryMaxAttempts", 3);
        ReflectionTestUtils.setField(generator, "aiRetryInitialBackoffMs", 1L);
        ReflectionTestUtils.setField(generator, "aiJsonModeEnabled", true);
    }

    private static ChatResponse ok(String text) {
        return ChatResponse.builder().aiMessage(AiMessage.from(text)).build();
    }

    private List<dev.langchain4j.data.message.ChatMessage> messages() {
        return List.of(UserMessage.from("请生成题目"));
    }

    @Test
    void chatContent_retriesTransientErrorThenSucceeds() {
        when(model.chat(anyList()))
                .thenThrow(new RuntimeException("503 Service Unavailable"))
                .thenThrow(new RuntimeException("429 rate limit exceeded"))
                .thenReturn(ok("{\"ok\":true}"));

        ChatResponse resp = generator.call(model, messages());

        assertEquals("{\"ok\":true}", resp.aiMessage().text());
        verify(model, times(3)).chat(anyList());
    }

    @Test
    void chatContent_doesNotRetryAuthError() {
        when(model.chat(anyList())).thenThrow(new RuntimeException("401 Unauthorized: invalid api key"));

        assertThrows(RuntimeException.class, () -> generator.call(model, messages()));
        verify(model, times(1)).chat(anyList());
    }

    @Test
    void chatContent_givesUpAfterMaxAttempts() {
        when(model.chat(anyList())).thenThrow(new RuntimeException("503 Service Unavailable"));

        assertThrows(RuntimeException.class, () -> generator.call(model, messages()));
        verify(model, times(3)).chat(anyList());
    }

    @Test
    void chatContent_retriesBlankResponse() {
        when(model.chat(anyList()))
                .thenReturn(ok("   "))
                .thenReturn(ok("真实内容"));

        assertEquals("真实内容", generator.call(model, messages()).aiMessage().text());
        verify(model, times(2)).chat(anyList());
    }

    @Test
    void chatContent_doesNotRetryWhenCircuitOpen() {
        generator.openBreaker();

        assertThrows(CircuitBreaker.CircuitBreakerOpenException.class,
                () -> generator.call(model, messages()));
        verify(model, never()).chat(anyList());
    }

    @Test
    void chatJson_sendsJsonResponseFormat() {
        when(model.chat(any(ChatRequest.class))).thenReturn(ok("{\"items\":[]}"));

        ChatResponse resp = generator.callJson(model, messages());

        assertEquals("{\"items\":[]}", resp.aiMessage().text());
        verify(model).chat(argThat((ChatRequest req) ->
                req.responseFormat() != null
                        && req.responseFormat().type() == dev.langchain4j.model.chat.request.ResponseFormatType.JSON));
    }

    @Test
    void chatJson_fallsBackToPlainCallWhenProviderRejectsResponseFormat() {
        // 供应商不认 response_format：第一次（JSON 模式）报错，回退后普通调用成功
        when(model.chat(any(ChatRequest.class)))
                .thenThrow(new RuntimeException("400 invalid_request_error: response_format type is not supported"));
        when(model.chat(anyList())).thenReturn(ok("{\"items\":[1]}"));

        ChatResponse resp = generator.callJson(model, messages());

        assertEquals("{\"items\":[1]}", resp.aiMessage().text());
        verify(model).chat(anyList());
    }

    @Test
    void chatJson_doesNotSwallowUnrelatedErrors() {
        when(model.chat(any(ChatRequest.class)))
                .thenThrow(new RuntimeException("401 Unauthorized: invalid api key"));

        assertThrows(RuntimeException.class, () -> generator.callJson(model, messages()));
        verify(model, never()).chat(anyList());
    }

    @Test
    void chatJson_usesPlainCallWhenJsonModeDisabled() {
        ReflectionTestUtils.setField(generator, "aiJsonModeEnabled", false);
        when(model.chat(anyList())).thenReturn(ok("plain"));

        assertEquals("plain", generator.callJson(model, messages()).aiMessage().text());
        verify(model, never()).chat(any(ChatRequest.class));
    }

    @Test
    void isRetryable_classifiesErrors() {
        assertTrue(AiGeneratorBase.isRetryable(new RuntimeException("502 Bad Gateway")));
        assertTrue(AiGeneratorBase.isRetryable(new java.net.SocketTimeoutException("Read timed out")));
        assertTrue(AiGeneratorBase.isRetryable(
                new RuntimeException("wrapper", new RuntimeException("connection reset"))));
        assertFalse(AiGeneratorBase.isRetryable(new RuntimeException("403 Forbidden")));
        assertFalse(AiGeneratorBase.isRetryable(new RuntimeException("insufficient balance")));
        assertFalse(AiGeneratorBase.isRetryable(new RuntimeException("400 invalid_request")));
        assertFalse(AiGeneratorBase.isRetryable(null));
    }
}
