package com.edumerge.web.sse;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SSE 传输层测试 —— 锁住三条线上事故级约定：
 * <ol>
 *   <li>不能并发 send（SseEmitter 非线程安全，并发会丢帧/抛已 completed）；</li>
 *   <li>[DONE] 之后不得再推数据，且 complete 只执行一次；</li>
 *   <li>取消后所有写入静默丢弃。</li>
 * </ol>
 */
class SseStreamTest {

    /**
     * 记录推送内容与并发进入。
     *
     * <p>{@code SseEventBuilder.build()} 返回的是 SSE 帧碎片（"data:" + payload + "

"），
     * 因此这里剥离帧标记，只保留业务载荷；注释帧（":text

"）单独收集。
     */
    static class CapturingEmitter extends SseEmitter {
        final List<Object> data = new ArrayList<>();
        final List<String> comments = new ArrayList<>();
        final AtomicInteger inFlight = new AtomicInteger(0);
        final AtomicInteger completeCount = new AtomicInteger(0);
        volatile boolean concurrentSendDetected = false;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (inFlight.incrementAndGet() > 1) {
                concurrentSendDetected = true;
            }
            try {
                for (ResponseBodyEmitter.DataWithMediaType item : builder.build()) {
                    Object value = item.getData();
                    if (value instanceof String text) {
                        if (text.startsWith(":")) {
                            synchronized (comments) {
                                comments.add(text);
                            }
                            continue;
                        }
                        if (text.equals("data:") || text.equals("event:") || text.equals("id:")
                                || text.equals("retry:") || text.isBlank()) {
                            continue;
                        }
                    }
                    synchronized (data) {
                        data.add(value);
                    }
                }
                Thread.sleep(0, 200_000); // 放大并发窗口
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
        }

        @Override
        public void complete() {
            completeCount.incrementAndGet();
        }

        List<Object> snapshot() {
            synchronized (data) {
                return List.copyOf(data);
            }
        }

        int commentCount() {
            synchronized (comments) {
                return comments.size();
            }
        }
    }

    @Test
    void send_deliversData() {
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);

        stream.send("hello");

        assertEquals(List.of("hello"), emitter.snapshot());
    }

    @Test
    void done_sendsDoneFrameOnceAndCompletes() {
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);

        stream.send("token");
        stream.done();
        stream.done(); // 幂等

        List<Object> events = emitter.snapshot();
        assertEquals("token", events.get(0));
        assertEquals("[DONE]", events.get(events.size() - 1));
        assertEquals(1, events.stream().filter("[DONE]"::equals).count(), "[DONE] 只能出现一次");
        assertEquals(1, emitter.completeCount.get(), "complete() 只能执行一次");
    }

    @Test
    void send_afterDone_isSilentlyDropped() {
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);

        stream.done();
        stream.send("late-token");

        assertFalse(emitter.snapshot().contains("late-token"), "[DONE] 之后不得再推数据");
    }

    @Test
    void cancel_dropsAllFurtherWrites() {
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);

        stream.cancel();
        stream.send("ignored");

        assertTrue(stream.isCancelled());
        assertTrue(emitter.snapshot().isEmpty());
    }

    @Test
    void send_isSerializedUnderConcurrency() throws Exception {
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);

        int threads = 4;
        int perThread = 40;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            final int id = t;
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        stream.send("t" + id + "-" + i);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertFalse(emitter.concurrentSendDetected, "SseStream 必须串行化 send（SseEmitter 非线程安全）");
        assertEquals(threads * perThread, emitter.snapshot().size());
    }

    @Test
    void heartbeat_stopsAfterDone() throws Exception {
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            stream.startHeartbeat(pool, 20L);
            // 等到至少一次心跳
            long deadline = System.currentTimeMillis() + 2_000;
            while (emitter.commentCount() == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertTrue(emitter.commentCount() > 0, "应至少发出一次心跳");

            stream.done();
            int afterDone = emitter.commentCount();
            Thread.sleep(150);
            assertEquals(afterDone, emitter.commentCount(), "完成后不得继续推送心跳");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void send_failureMarksCancelled() {
        SseEmitter broken = new SseEmitter() {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                throw new IOException("broken pipe");
            }
        };
        SseStream stream = new SseStream(broken, null, false);

        stream.send("x");

        assertTrue(stream.isCancelled(), "写入失败应视为客户端断开并置为取消");
    }

    @Test
    void send_mapPayload_isDeliveredAsSingleFrame() {
        // 前端按 event.data 解析 JSON：业务对象必须原样作为单帧载荷，不能被拆成碎片
        CapturingEmitter emitter = new CapturingEmitter();
        SseStream stream = new SseStream(emitter, null, false);

        stream.send(java.util.Map.of("k", "v"));

        assertEquals(1, emitter.snapshot().size());
        assertEquals(java.util.Map.of("k", "v"), emitter.snapshot().get(0));
    }
}
