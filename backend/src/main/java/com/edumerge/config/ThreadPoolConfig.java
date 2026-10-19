package com.edumerge.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 自定义线程池配置 — 用于文档处理流水线和通用异步任务
 *
 * <p><b>身份传播约定</b>：所有跨线程的 SecurityContext 一律靠
 * {@link DelegatingSecurityContextExecutorService} 显式传递（提交时捕获、执行完恢复），
 * <b>不再</b>依赖 {@code SecurityContextHolder.MODE_INHERITABLETHREADLOCAL}：
 * 那个全局开关靠「线程创建时继承」，而池线程是复用的 —— 结果是身份可能来自
 * 任意一个早已结束的请求，既不可预期也无法排查。
 */
@Configuration
public class ThreadPoolConfig {

    @Value("${app.async.core-pool-size:4}")
    private int asyncCorePoolSize;

    @Value("${app.async.max-pool-size:16}")
    private int asyncMaxPoolSize;

    @Value("${app.async.queue-capacity:100}")
    private int asyncQueueCapacity;

    /**
     * 文档处理专用线程池 — 用于并发向量化和异步大纲生成
     * 核心线程数=4, 最大线程数=8, 队列容量=32
     *
     * <p>包一层 SecurityContext 代理：任务里若用到当前用户（如模型路由、缓存 key），
     * 拿到的是提交方（请求线程）的身份，而不是线程池里残留的某个旧身份。
     */
    @Bean("documentTaskExecutor")
    public ExecutorService documentTaskExecutor() {
        return new DelegatingSecurityContextExecutorService(new ThreadPoolExecutor(
                4, 8,
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(32),
                new NamedThreadFactory("doc-task"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        ));
    }

    /**
     * 通用异步任务线程池 — 用于 SSE 流式对话等非文档处理的异步任务
     * 替代默认的 ForkJoinPool，避免文档处理任务与通用异步任务互相争抢线程
     * 使用 DelegatingSecurityContextExecutorService 包装，自动传播 SecurityContext 到异步线程
     */
    @Bean("asyncExecutor")
    public ExecutorService asyncExecutor() {
        ExecutorService delegate = new ThreadPoolExecutor(
                asyncCorePoolSize, asyncMaxPoolSize,
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(asyncQueueCapacity),
                new NamedThreadFactory("edumerge-async"),
                new ThreadPoolExecutor.CallerRunsPolicy()
        );
        return new DelegatingSecurityContextExecutorService(delegate);
    }

    /** 带命名前缀的线程工厂，方便日志排查 */
    private static class NamedThreadFactory implements ThreadFactory {
        private final AtomicInteger counter = new AtomicInteger(1);
        private final String prefix;

        NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, prefix + "-" + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    }
}
