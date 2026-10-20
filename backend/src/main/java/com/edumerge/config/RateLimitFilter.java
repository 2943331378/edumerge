package com.edumerge.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 基于 IP 的 API 限流过滤器 — 固定窗口计数器
 *
 * 计数走 Redis（Lua 原子 INCR + 首次 PEXPIRE），多实例部署下限流全局生效；
 * Redis 不可用时熔断 30s 并回退进程内存计数，避免 Redis 故障拖慢所有请求。
 *
 * 保护敏感端点免受暴力破解和恶意刷接口：
 * - /auth/login: 10 次/分钟 (防暴力破解)
 * - /auth/register: 5 次/分钟 (防批量注册)
 * - 全局默认: 120 次/分钟 (防 DDoS)
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final StringRedisTemplate stringRedisTemplate;

    public RateLimitFilter(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /** Redis 限流 key 前缀（与其他业务 key 前缀风格一致） */
    private static final String REDIS_KEY_PREFIX = "ratelimit:";

    /**
     * 原子限流脚本: INCR 计数, 首次命中时 PEXPIRE 设窗口。
     * 用 Lua 保证 INCR + PEXPIRE 原子性, 避免 EXPIRE 单独执行失败导致计数 key 永不过期。
     */
    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                    + "return c",
            Long.class);

    /** Redis 熔断时长: 连接异常后 30s 内不再尝试 Redis, 期间全部走内存兜底 */
    private static final long REDIS_DOWN_RETRY_MS = 30_000;

    /** Redis 熔断截止时间戳 (0 = Redis 正常); 单写者场景, volatile 保证可见性 */
    private volatile long redisDownUntil = 0L;

    /** IP → 窗口计数状态（Redis 故障时的内存兜底） */
    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    /** 端点限流配置（key 含 HTTP method，避免 GET 查询被 POST 限制误伤） */
    private static final Map<String, RateLimit> ENDPOINT_LIMITS = Map.ofEntries(
            Map.entry("POST /auth/login", new RateLimit(10, 60_000)),
            Map.entry("POST /auth/register", new RateLimit(5, 60_000)),
            Map.entry("POST /auth/forgot-password", new RateLimit(5, 60_000)),
            Map.entry("POST /auth/reset-password", new RateLimit(10, 60_000)),
            Map.entry("POST /auth/send-register-code", new RateLimit(5, 60_000)),
            // L2: AI 生成类端点单独限流（消耗配额，防滥用/误用）
            Map.entry("POST /quizzes/generate", new RateLimit(10, 60_000)),
            Map.entry("POST /flashcards/generate", new RateLimit(10, 60_000)),
            Map.entry("POST /notes/generate", new RateLimit(10, 60_000)),
            Map.entry("POST /exam/sessions", new RateLimit(10, 60_000)),
            // AI 资料生成（前缀匹配同时覆盖 /outline 与确认接口；大纲+确认=一个任务 2 次请求，5 次/分钟=2 个任务余量）
            Map.entry("POST /documents/ai-generate", new RateLimit(10, 60_000))
    );

    /** 全局默认限流 */
    private static final RateLimit GLOBAL_LIMIT = new RateLimit(120, 60_000);

    /**
     * 会消耗模型 token 的端点（用户级日配额的作用范围）。
     *
     * <p>为什么需要第二层：IP 限流只能拦住"打得快"，拦不住"打得久"——
     * 单个用户一天内每分钟打 9 次、每次生成几千 token，是合法请求，但账单会失控。
     * 这里按「用户 + 自然日」计总次数。
     *
     * <p><b>用正则而不是前缀</b>：路径里有 {@code {docId}} 这类变量，前缀匹配要么漏
     * （/documents/{id}/outline/regenerate），要么误伤（/documents/upload 不是 AI）。
     * 改动端点时请同步这里；{@code RateLimitFilterTest} 会校验真实路径能被命中。
     */
    private static final List<java.util.regex.Pattern> AI_ENDPOINTS = List.of(
            // ===== 对话类（真实 SSE 路由：LearningChatController 挂 /chat，TutorChatController 挂 /chat/v2）=====
            java.util.regex.Pattern.compile("^POST /chat/stream$"),
            java.util.regex.Pattern.compile("^POST /chat/v2/stream$"),
            java.util.regex.Pattern.compile("^POST /chat/v2/actions/confirm$"),
            java.util.regex.Pattern.compile("^POST /rag/chat$"),
            // 老路径兼容（保留一个发布周期，见 AGENTS.md API 版本化策略）
            java.util.regex.Pattern.compile("^POST /chat$"),
            java.util.regex.Pattern.compile("^POST /chat/v2$"),
            // ===== 内容生成（真实 SSE 路由：/notes/stream、/mindmap/stream、/slides/stream）=====
            java.util.regex.Pattern.compile("^POST /quizzes/generate$"),
            java.util.regex.Pattern.compile("^POST /flashcards/generate$"),
            java.util.regex.Pattern.compile("^POST /notes(/generate|/stream)?$"),
            java.util.regex.Pattern.compile("^POST /mindmap(/generate|/stream)?$"),
            java.util.regex.Pattern.compile("^POST /slides(/stream)?$"),
            // 幻灯片失败重试会重新调用模型
            java.util.regex.Pattern.compile("^POST /slides/[^/]+/retry$"),
            java.util.regex.Pattern.compile("^POST /lectures(/.*)?$"),
            java.util.regex.Pattern.compile("^POST /essays/.+$"),
            java.util.regex.Pattern.compile("^POST /flownote/extract$"),
            java.util.regex.Pattern.compile("^POST /knowledge-graph/generate$"),
            java.util.regex.Pattern.compile("^POST /study-plan/generate$"),
            // ===== 组卷 / 章节生成 =====
            java.util.regex.Pattern.compile("^POST /exam/sessions$"),
            java.util.regex.Pattern.compile("^POST /exam/documents/.+$"),
            // ===== AI 资料生成与大纲重生成 =====
            java.util.regex.Pattern.compile("^POST /documents/ai-generate(/.*)?$"),
            java.util.regex.Pattern.compile("^POST /documents/[^/]+/outline/regenerate$"),
            // ===== 学习诊断 Agent（内部会发起模型调用）=====
            java.util.regex.Pattern.compile("^POST /agent(/plan)?$")
    );

    /** 用户级 AI 日配额（0 或负数 = 关闭） */
    @org.springframework.beans.factory.annotation.Value("${app.ai.quota.daily-calls:300}")
    private int aiDailyQuota;

    /**
     * 全局实例级 AI 并发上限（同一进程内同时进行中的 AI 请求数，SSE 计入直到流真正结束）。
     * 0 或负数 = 关闭。默认 2：生产 ECS 内存约 2GB，并发过多会 OOM 且拖慢所有用户。
     */
    @org.springframework.beans.factory.annotation.Value("${app.ai.max-concurrent-requests:2}")
    private int aiMaxConcurrentRequests = 2;

    /** 并发门闸（惰性创建；容量变化时重建，仅测试/热更新场景会发生） */
    private AiConcurrencyGate aiGate;

    private synchronized AiConcurrencyGate concurrencyGate() {
        if (aiGate == null || aiGate.capacity() != aiMaxConcurrentRequests) {
            aiGate = new AiConcurrencyGate(aiMaxConcurrentRequests);
        }
        return aiGate;
    }

    /** 当前进行中的 AI 请求数（测试与观测用） */
    synchronized int aiInFlightRequests() {
        return aiGate == null ? 0 : aiGate.inFlight();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientIp = getClientIp(request);

        // 去掉 context-path 前缀，key 含 HTTP method（区分 GET 查询与 POST 写操作）
        String path = request.getRequestURI();
        String apiPath = path.startsWith("/api") ? path.substring(4) : path;
        String endpoint = request.getMethod() + " " + apiPath;

        // 查找端点特定限流或使用全局默认
        RateLimit limit = ENDPOINT_LIMITS.getOrDefault(endpoint, GLOBAL_LIMIT);

        String counterKey = clientIp + ":" + getLimitKey(endpoint);

        if (!tryAcquire(counterKey, limit)) {
            log.warn("[限流] IP={} 触发限流: {} ({}次/{}秒)", clientIp, endpoint,
                    limit.maxRequests, limit.windowMs / 1000);
            sendTooManyRequests(response, "请求过于频繁，请稍后再试");
            return;
        }

        // 第二层：AI 端点（仅已登录用户；匿名交给安全链返回 401）。
        // 顺序：先占全局并发槽，再扣用户级日配额。并发被拒时尚未扣配额，系统忙不消耗用户当日次数。
        AiConcurrencyGate.Slot slot = null;
        if (isAiEndpoint(endpoint)) {
            Long userId = currentUserId();
            if (userId != null) {
                if (aiMaxConcurrentRequests > 0) {
                    slot = concurrencyGate().tryAcquire(System.currentTimeMillis());
                    if (slot == null) {
                        log.warn("[AI并发] userId={} 全局 AI 并发已达上限 {}: {}", userId, aiMaxConcurrentRequests, endpoint);
                        response.setHeader("Retry-After", "5");
                        sendTooManyRequests(response, "AI 助手当前同时处理的请求较多，请 5 秒后再试");
                        return;
                    }
                }
                boolean allowed;
                try {
                    allowed = tryAcquireDailyAiQuota(userId);
                } catch (RuntimeException e) {
                    if (slot != null) slot.release();
                    throw e;
                }
                if (!allowed) {
                    if (slot != null) slot.release();
                    log.warn("[AI配额] userId={} 今日 AI 调用已达上限 {}: {}", userId, aiDailyQuota, endpoint);
                    sendTooManyRequests(response, "今日 AI 生成次数已达上限，请明天再试");
                    return;
                }
            }
        }

        proceed(request, response, filterChain, slot);
    }

    /**
     * 放行并管理并发槽位的生命周期。
     *
     * <p>同步请求：返回（或抛异常）即释放。SSE 等异步请求：{@code doFilter} 返回时业务线程已退出，
     * 但流仍在推送，槽位必须交给 {@link AsyncListener}，在 complete / error / timeout 时才释放。
     */
    private void proceed(HttpServletRequest request, HttpServletResponse response,
                         FilterChain chain, AiConcurrencyGate.Slot slot) throws ServletException, IOException {
        if (slot == null) {
            chain.doFilter(request, response);
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            if (!(request.isAsyncStarted() && attachAsyncRelease(request, slot))) {
                slot.release();
            }
        }
    }

    /**
     * 把槽位释放挂到异步上下文上。返回 false 表示挂载失败，调用方需立即释放（不泄漏）。
     */
    private boolean attachAsyncRelease(HttpServletRequest request, AiConcurrencyGate.Slot slot) {
        try {
            AsyncContext asyncContext = request.getAsyncContext();
            asyncContext.addListener(new SlotReleasingAsyncListener(slot));
            // 注册竞态：若挂载期间异步已经结束，监听器可能不再触发，这里兜底释放（release 幂等）
            if (!request.isAsyncStarted()) {
                slot.release();
            }
            return true;
        } catch (RuntimeException e) {
            log.warn("[AI并发] 异步监听注册失败，立即释放并发槽: {}", e.toString());
            return false;
        }
    }

    /** 该端点是否消耗模型 token（决定是否计入用户级日配额） */
    static boolean isAiEndpoint(String endpoint) {
        for (java.util.regex.Pattern pattern : AI_ENDPOINTS) {
            if (pattern.matcher(endpoint).matches()) {
                return true;
            }
        }
        return false;
    }

    /** 当前登录用户；未认证（或匿名端点）返回 null，不参与用户级配额 */
    private Long currentUserId() {
        var auth = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof com.edumerge.security.AuthUser u) {
            return u.getUserId();
        }
        return null;
    }

    /**
     * 用户级「自然日」配额：key 带日期，窗口到次日零点。
     * 与 IP 限流共用同一套 Redis Lua + 熔断降级逻辑。
     */
    private boolean tryAcquireDailyAiQuota(Long userId) {
        if (aiDailyQuota <= 0) {
            return true; // 通过配置关闭
        }
        long now = System.currentTimeMillis();
        java.time.LocalDate today = java.time.LocalDate.now();
        long millisUntilMidnight = java.time.Duration.between(
                java.time.LocalDateTime.now(),
                today.plusDays(1).atStartOfDay()).toMillis();
        long windowMs = Math.max(millisUntilMidnight, 60_000L);
        return tryAcquire("ai:daily:" + userId + ":" + today,
                new RateLimit(aiDailyQuota, windowMs));
    }

    /**
     * 尝试获取一次配额：优先 Redis（多实例共享计数），Redis 故障时熔断降级内存计数
     */
    private boolean tryAcquire(String counterKey, RateLimit limit) {
        long now = System.currentTimeMillis();
        if (now >= redisDownUntil) {
            try {
                Long count = stringRedisTemplate.execute(
                        RATE_LIMIT_SCRIPT,
                        List.of(REDIS_KEY_PREFIX + counterKey),
                        String.valueOf(limit.windowMs()));
                return count == null || count <= limit.maxRequests;
            } catch (Exception e) {
                // 熔断: 30s 内不再尝试 Redis, 避免 Redis 宕机时每个请求都等待连接超时
                redisDownUntil = now + REDIS_DOWN_RETRY_MS;
                log.warn("[限流] Redis 不可用, 降级为内存限流 ({}s 内不再尝试 Redis): {}",
                        REDIS_DOWN_RETRY_MS / 1000, e.getMessage());
            }
        }
        return tryAcquireLocal(counterKey, limit);
    }

    /** 内存兜底限流（原实现逻辑，仅在 Redis 熔断期间使用） */
    private boolean tryAcquireLocal(String counterKey, RateLimit limit) {
        WindowCounter counter = counters.computeIfAbsent(counterKey,
                k -> new WindowCounter(limit.windowMs()));

        // 防止内存泄漏: map 超过阈值时清理过期条目
        if (counters.size() > 10_000) {
            long now = System.currentTimeMillis();
            counters.entrySet().removeIf(entry ->
                    now - entry.getValue().windowStart > entry.getValue().windowMs * 2);
        }

        return counter.tryAcquire(limit.maxRequests);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 只过滤 API 请求，放行静态资源和 actuator
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.startsWith("/api/actuator");
    }

    private String getLimitKey(String endpoint) {
        for (String key : ENDPOINT_LIMITS.keySet()) {
            if (endpoint.startsWith(key)) return key;
        }
        return "_global";
    }

    private String getClientIp(HttpServletRequest request) {
        // 优先信任 nginx 设置的 X-Real-IP（真实客户端 IP，不可被客户端伪造）
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        // X-Forwarded-For 是追加式代理链：客户端可伪造开头部分，须取最后一个（最接近本服务的代理追加值）
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] parts = forwarded.split(",");
            return parts[parts.length - 1].trim();
        }
        return request.getRemoteAddr();
    }

    private void sendTooManyRequests(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), Map.of(
                "code", 429,
                "message", message
        ));
    }

    /** 固定窗口计数器 */
    static class WindowCounter {
        private final long windowMs;
        private volatile long windowStart;
        private final AtomicInteger count = new AtomicInteger(0);

        WindowCounter(long windowMs) {
            this.windowMs = windowMs;
            this.windowStart = System.currentTimeMillis();
        }

        boolean tryAcquire(int maxRequests) {
            long now = System.currentTimeMillis();
            // 窗口过期则重置
            if (now - windowStart >= windowMs) {
                synchronized (this) {
                    if (now - windowStart >= windowMs) {
                        windowStart = now;
                        count.set(0);
                    }
                }
            }
            return count.incrementAndGet() <= maxRequests;
        }
    }

    /**
     * 异步生命周期监听：complete / error / timeout 释放槽位。
     * 容器在同一请求再次 startAsync 时不会沿用旧监听器，因此 onStartAsync 中要在新上下文上重新挂载。
     */
    static final class SlotReleasingAsyncListener implements AsyncListener {
        private final AiConcurrencyGate.Slot slot;

        SlotReleasingAsyncListener(AiConcurrencyGate.Slot slot) {
            this.slot = slot;
        }

        @Override
        public void onComplete(AsyncEvent event) {
            slot.release();
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            slot.release();
        }

        @Override
        public void onError(AsyncEvent event) {
            slot.release();
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            try {
                event.getAsyncContext().addListener(this);
            } catch (RuntimeException e) {
                log.warn("[AI并发] 重新挂载异步监听失败，立即释放并发槽: {}", e.toString());
                slot.release();
            }
        }
    }

    /**
     * 全局 AI 并发门闸：Semaphore 计数 + 持有槽位集合。
     * 槽位超过 {@link #MAX_HOLD_MS} 仍未释放（异常路径漏网）时，在下一次拒绝时惰性回收，避免永久占满。
     */
    static final class AiConcurrencyGate {
        /** 长于最长 SSE 超时（讲解文稿 30 分钟） */
        static final long MAX_HOLD_MS = 40 * 60_000L;

        private final int capacity;
        private final Semaphore permits;
        private final Set<Slot> held = ConcurrentHashMap.newKeySet();

        AiConcurrencyGate(int capacity) {
            this.capacity = capacity;
            this.permits = new Semaphore(capacity);
        }

        int capacity() {
            return capacity;
        }

        int inFlight() {
            return capacity - permits.availablePermits();
        }

        /** 获取一个槽位；已满返回 null（不阻塞） */
        Slot tryAcquire(long now) {
            if (!permits.tryAcquire()) {
                reclaimExpired(now);
                if (!permits.tryAcquire()) {
                    return null;
                }
            }
            Slot slot = new Slot(now);
            held.add(slot);
            return slot;
        }

        private void reclaimExpired(long now) {
            for (Slot slot : held) {
                if (now - slot.acquiredAt > MAX_HOLD_MS) {
                    log.warn("[AI并发] 并发槽持有超过 {} 分钟仍未释放，强制回收", MAX_HOLD_MS / 60_000);
                    slot.release();
                }
            }
        }

        /** 单个槽位；release 幂等（AtomicBoolean CAS），多条结束路径重复调用只归还一次 */
        final class Slot {
            private final long acquiredAt;
            private final AtomicBoolean released = new AtomicBoolean(false);

            Slot(long acquiredAt) {
                this.acquiredAt = acquiredAt;
            }

            void release() {
                if (released.compareAndSet(false, true)) {
                    held.remove(this);
                    permits.release();
                }
            }
        }
    }

    record RateLimit(int maxRequests, long windowMs) {}
}
