package com.edumerge.ai.model;

import java.util.function.Supplier;

/**
 * 请求级模型上下文 —— 承载「当前这次生成属于哪个用户」，供模型路由使用。
 *
 * <p>为什么不直接用 {@code SecurityContext}：模型调用会发生在
 * 并行分批生成的子线程（{@code AiGeneratorBase.parallelGenerate}）、
 * RabbitMQ 消费线程、SSE 回调线程中，这些线程都拿不到 SecurityContext。
 *
 * <p>因此这里用 ThreadLocal 承载，并提供两种跨线程传递手段：
 * <ul>
 *   <li>{@link #wrap(Runnable)} / {@link #wrap(Supplier)} —— 提交任务前包装，子线程内可见</li>
 *   <li>{@link #callWith(Long, Supplier)} —— 已知用户时显式指定</li>
 * </ul>
 *
 * <p><b>注意</b>：不要依赖 InheritableThreadLocal —— 线程池中的线程是复用的，
 * 继承只发生在线程创建时，复用时会拿到上一个任务的残留值。
 */
public final class ModelContextHolder {

    private static final ThreadLocal<Long> CURRENT_USER_ID = new ThreadLocal<>();

    private ModelContextHolder() {
    }

    public static void setUserId(Long userId) {
        if (userId == null) {
            CURRENT_USER_ID.remove();
        } else {
            CURRENT_USER_ID.set(userId);
        }
    }

    /** 当前线程绑定的用户，未绑定时返回 null */
    public static Long getUserId() {
        return CURRENT_USER_ID.get();
    }

    public static void clear() {
        CURRENT_USER_ID.remove();
    }

    /** 捕获当前值，供跨线程传递 */
    public static Long capture() {
        return CURRENT_USER_ID.get();
    }

    /**
     * 用当前上下文包装任务：子线程内可见，执行完恢复原值，
     * 避免污染线程池中复用的线程。
     */
    public static Runnable wrap(Runnable task) {
        Long captured = capture();
        return () -> {
            Long previous = CURRENT_USER_ID.get();
            setUserId(captured);
            try {
                task.run();
            } finally {
                setUserId(previous);
            }
        };
    }

    /** 同 {@link #wrap(Runnable)}，用于有返回值的任务 */
    public static <T> Supplier<T> wrap(Supplier<T> task) {
        Long captured = capture();
        return () -> {
            Long previous = CURRENT_USER_ID.get();
            setUserId(captured);
            try {
                return task.get();
            } finally {
                setUserId(previous);
            }
        };
    }

    /** 在指定用户上下文中执行，执行完恢复原值 */
    public static <T> T callWith(Long userId, Supplier<T> action) {
        Long previous = CURRENT_USER_ID.get();
        setUserId(userId);
        try {
            return action.get();
        } finally {
            setUserId(previous);
        }
    }
}
