package com.edumerge.web.sse;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import jakarta.servlet.http.HttpServletResponse;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * SSE 传输层 —— 全项目唯一的「怎么把事件推给前端」实现。
 *
 * <p>抽象动机：此前 7 个 Controller 各自复制了一份 {@code emit} / {@code sendDoneAndComplete}
 * （共 6 份完成序列、22 处 {@code new SseEmitter}），差异只在「要不要加锁、要不要 flush」。
 * 结果是同一个 bug 要修 6 遍，而这类 bug 的代价极高：
 *
 * <ul>
 *   <li><b>并发 send</b>：{@code SseEmitter} 不是线程安全的，多线程同时写会抛
 *       {@code IllegalStateException: ResponseBodyEmitter has already completed} 或直接丢帧；
 *       本类用内部锁串行化所有写入（含心跳），从根上消掉这一类问题。</li>
 *   <li><b>[DONE] 后立刻 complete</b>：会触发
 *       {@code ERR_INCOMPLETE_CHUNKED_ENCODING}；本类固定「[DONE] → flush → 200ms → complete」。</li>
 *   <li><b>重复完成</b>：所有路径都走 {@link #done()} 的 CAS 守卫，重复调用是空操作。</li>
 * </ul>
 *
 * <p>本类只负责<b>传输</b>：事件名与载荷结构由调用方构造，避免把业务语义耦合进来。
 */
@Slf4j
public final class SseStream {

    /** [DONE] 与 complete() 之间的固定间隔：给浏览器/Tomcat 时间把最后一帧冲出去 */
    private static final long DONE_FLUSH_DELAY_MS = 200;

    private final SseEmitter emitter;
    private final HttpServletResponse response;
    private final boolean flushOnSend;

    /** 串行化所有 send（SseEmitter 非线程安全） */
    private final Object lock = new Object();

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean completed = new AtomicBoolean(false);

    /** 包内可见（供单测注入可观察的 emitter） */
    SseStream(SseEmitter emitter, HttpServletResponse response, boolean flushOnSend) {
        this.emitter = emitter;
        this.response = response;
        this.flushOnSend = flushOnSend;
    }

    /**
     * 创建流并安装生命周期钩子：客户端断开 / 超时 / 出错都置为「已取消」，
     * 让业务侧的长循环能及时刹车（这是取消语义的唯一入口）。
     */
    public static SseStream open(long timeoutMillis, HttpServletResponse response) {
        return open(timeoutMillis, response, false);
    }

    /**
     * @param flushOnSend 每次 send 后是否立即 flush。仅用于需要「逐帧即时可见」且带心跳的
     *                    长会话（讲解文稿）；其余场景交给容器默认刷新以免逐 token flush 拖慢吞吐。
     */
    public static SseStream open(long timeoutMillis, HttpServletResponse response, boolean flushOnSend) {
        if (response != null) {
            response.setHeader("Cache-Control", "no-cache");
            response.setHeader("X-Accel-Buffering", "no");
        }
        SseEmitter emitter = new SseEmitter(timeoutMillis);
        SseStream stream = new SseStream(emitter, response, flushOnSend);
        emitter.onTimeout(() -> {
            stream.cancelled.set(true);
            log.warn("SSE 超时，标记取消");
        });
        emitter.onError(e -> {
            stream.cancelled.set(true);
            log.debug("SSE 连接错误，标记取消: {}", e != null ? e.getMessage() : "unknown");
        });
        emitter.onCompletion(() -> {
            stream.cancelled.set(true);
            log.debug("SSE 连接关闭，标记取消");
        });
        return stream;
    }

    public SseEmitter emitter() {
        return emitter;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public boolean isCompleted() {
        return completed.get();
    }

    /** 主动取消（业务判定该停止推送时调用） */
    public void cancel() {
        cancelled.set(true);
    }

    /**
     * 推送一条事件。取消/已完成后静默丢弃；写入失败视为客户端断开，自动置取消。
     */
    public void send(Object data) {
        if (cancelled.get() || completed.get()) {
            return;
        }
        try {
            synchronized (lock) {
                emitter.send(SseEmitter.event().data(data));
                if (flushOnSend) {
                    flush();
                }
            }
        } catch (Exception e) {
            cancelled.set(true);
            log.debug("SSE 推送失败，标记取消: {}", e.getMessage());
        }
    }

    /** 推送一条注释帧（心跳，不产生 data 事件） */
    public void comment(String text) {
        if (cancelled.get() || completed.get()) {
            return;
        }
        try {
            synchronized (lock) {
                emitter.send(SseEmitter.event().comment(text));
                if (flushOnSend) {
                    flush();
                }
            }
        } catch (Exception e) {
            cancelled.set(true);
            log.debug("SSE 心跳失败，标记取消: {}", e.getMessage());
        }
    }

    /**
     * 正常收尾：推送 {@code [DONE]} → flush → 延迟 200ms → complete。
     *
     * <p>CAS 守卫保证幂等：多条退出路径（正常完成 / 异常兜底 / 取消）重复调用都是空操作。
     */
    public void done() {
        if (!completed.compareAndSet(false, true)) {
            return;
        }
        try {
            synchronized (lock) {
                emitter.send(SseEmitter.event().data("[DONE]"));
                flush();
            }
        } catch (Exception e) {
            log.debug("SSE [DONE] 推送失败: {}", e.getMessage());
        }
        sleepQuietly(DONE_FLUSH_DELAY_MS);
        try {
            emitter.complete();
        } catch (Exception e) {
            log.debug("SSE complete 失败: {}", e.getMessage());
        }
    }

    /**
     * 启动周期性心跳。客户端/负载均衡空闲超时（宝塔 nginx 常见 60s）会在长任务期间断连，
     * 心跳是唯一能让连接活到生成结束的手段。
     */
    public void startHeartbeat(ExecutorService executor, long intervalMillis) {
        scheduleHeartbeat(executor, intervalMillis);
    }

    private void scheduleHeartbeat(ExecutorService executor, long intervalMillis) {
        CompletableFuture.delayedExecutor(intervalMillis, TimeUnit.MILLISECONDS, executor).execute(() -> {
            if (cancelled.get() || completed.get()) {
                return;
            }
            comment("heartbeat");
            scheduleHeartbeat(executor, intervalMillis);
        });
    }

    private void flush() {
        if (response == null) {
            return;
        }
        try {
            response.flushBuffer();
        } catch (Exception e) {
            // 响应已提交/连接关闭时 flush 会抛，交由下一次 send 的失败分支统一处理
            log.trace("SSE flush 失败: {}", e.getMessage());
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
