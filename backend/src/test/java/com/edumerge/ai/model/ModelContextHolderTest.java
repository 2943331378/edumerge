package com.edumerge.ai.model;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 模型上下文跨线程传递测试。
 *
 * <p>这是整个用户自选模型功能最容易出 bug 的地方：并行分批生成会在子线程里调模型，
 * 而 ThreadLocal 不会自动跨线程。若这里失效，现象是「用户选了模型但没生效」，
 * 且日志上看不出任何异常。
 */
class ModelContextHolderTest {

    @AfterEach
    void tearDown() {
        ModelContextHolder.clear();
    }

    @Test
    void wrap_propagatesUserIdIntoAnotherThread() throws Exception {
        ModelContextHolder.setUserId(42L);
        Supplier<Long> wrapped = ModelContextHolder.wrap(ModelContextHolder::getUserId);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertEquals(42L, pool.submit(wrapped::get).get(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void wrap_propagatesNullWhenNoContextBound() throws Exception {
        Supplier<Long> wrapped = ModelContextHolder.wrap(ModelContextHolder::getUserId);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertNull(pool.submit(wrapped::get).get(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void wrap_restoresCallerValueAfterExecution() {
        ModelContextHolder.setUserId(1L);
        Runnable wrapped = ModelContextHolder.wrap(() -> assertEquals(1L, ModelContextHolder.getUserId()));

        ModelContextHolder.setUserId(2L);
        wrapped.run();

        // 包装任务执行完必须恢复调用方的值，不能污染复用线程
        assertEquals(2L, ModelContextHolder.getUserId());
    }

    @Test
    void wrap_restoresCallerValueWhenTaskThrows() {
        ModelContextHolder.setUserId(1L);
        // 显式转型排除歧义：始终抛异常的 lambda 同时符合 Runnable 与 Supplier
        Runnable wrapped = ModelContextHolder.wrap((Runnable) () -> {
            throw new IllegalStateException("boom");
        });

        ModelContextHolder.setUserId(2L);
        try {
            wrapped.run();
        } catch (IllegalStateException ignored) {
            // 预期抛出
        }

        assertEquals(2L, ModelContextHolder.getUserId());
    }

    @Test
    void callWith_temporarilyOverridesAndRestores() {
        ModelContextHolder.setUserId(1L);

        Long observed = ModelContextHolder.callWith(9L, ModelContextHolder::getUserId);

        assertEquals(9L, observed);
        assertEquals(1L, ModelContextHolder.getUserId());
    }
}
