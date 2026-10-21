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

    /** 配额服务：按 credits 权重扣减，替代 v1 的「用户级日调用次数」 */
    private final com.edumerge.quota.QuotaService quotaService;

    public RateLimitFilter(StringRedisTemplate stringRedisTemplate,
                           com.edumerge.quota.QuotaService quotaService) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.quotaService = quotaService;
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
     * AI 端点 → 配额归类（v2：按成本权重扣减，不再按调用次数）。
     *
     * <p>为什么需要第二层：IP 限流只能拦住"打得快"，拦不住"打得久"——
     * 单个用户一天内每分钟打 9 次、每次生成几千 token，是合法请求，但账单会失控。
     *
     * <p><b>用正则而不是前缀</b>：路径里有 {@code {docId}} 这类变量，前缀匹配要么漏
     * （/documents/{id}/outline/regenerate），要么误伤（/documents/upload 不是 AI）。
     *
     * <p><b>顺序有意义</b>：具体规则必须排在宽泛规则之前。{@code /documents/ai-generate/outline}
     * 若排在 {@code /documents/ai-generate} 之后，会被归成 DOC_GEN（15 额度）而不是 OUTLINE_GEN（4）。
     * {@code kind == null} 表示「进并发闸门但<b>不扣配额</b>」——取消类请求属于此列。
     *
     * <p>改动端点时请同步这里；{@code RateLimitFilterTest} 会校验真实路径能被命中。
     */
    private static final List<AiEndpoint> AI_ENDPOINTS = List.of(
            // ===== 对话（真实 SSE 路由：LearningChatController 挂 /chat，TutorChatController 挂 /chat/v2）=====
            // 含 /chat/stream、/chat/v2/stream、/chat/v2/actions/confirm、老路径 /chat、/chat/v2
            new AiEndpoint(pattern("^POST /chat(/.*)?$"), com.edumerge.quota.QuotaKind.CHAT),
            new AiEndpoint(pattern("^POST /rag/chat$"), com.edumerge.quota.QuotaKind.CHAT),
            // ===== 内容生成 =====
            new AiEndpoint(pattern("^POST /quizzes/generate$"), com.edumerge.quota.QuotaKind.QUIZ_GEN),
            new AiEndpoint(pattern("^POST /flashcards/generate$"), com.edumerge.quota.QuotaKind.CARD_GEN),
            new AiEndpoint(pattern("^POST /notes(/generate|/stream)?$"), com.edumerge.quota.QuotaKind.NOTE_GEN),
            new AiEndpoint(pattern("^POST /mindmap(/generate|/stream)?$"), com.edumerge.quota.QuotaKind.MINDMAP_GEN),
            new AiEndpoint(pattern("^POST /slides(/stream)?$"), com.edumerge.quota.QuotaKind.SLIDE_GEN),
            // 幻灯片失败重试会重新调用模型
            new AiEndpoint(pattern("^POST /slides/[^/]+/retry$"), com.edumerge.quota.QuotaKind.SLIDE_GEN),
            // ===== 讲解文稿 =====
            new AiEndpoint(pattern("^POST /lectures(/.*)?$"), com.edumerge.quota.QuotaKind.LECTURE_GEN),
            // ===== 作文 / 流程笔记 / 知识图谱 / 学习计划 =====
            new AiEndpoint(pattern("^POST /essays/.+$"), com.edumerge.quota.QuotaKind.ESSAY_GRADE),
            new AiEndpoint(pattern("^POST /flownote/extract$"), com.edumerge.quota.QuotaKind.FLOW_NOTE_GEN),
            new AiEndpoint(pattern("^POST /knowledge-graph/generate$"), com.edumerge.quota.QuotaKind.KNOWLEDGE_GRAPH_GEN),
            new AiEndpoint(pattern("^POST /study-plan/generate$"), com.edumerge.quota.QuotaKind.STUDY_PLAN_GEN),
            // ===== 组卷 / 章节生成 =====
            new AiEndpoint(pattern("^POST /exam/sessions$"), com.edumerge.quota.QuotaKind.EXAM_GEN),
            new AiEndpoint(pattern("^POST /exam/documents/.+$"), com.edumerge.quota.QuotaKind.EXAM_GEN),
            // ===== AI 资料生成（先具体后宽泛）=====
            new AiEndpoint(pattern("^POST /documents/ai-generate/outline$"), com.edumerge.quota.QuotaKind.OUTLINE_GEN),
            new AiEndpoint(pattern("^POST /documents/ai-generate/[^/]+/cancel$"), null),
            new AiEndpoint(pattern("^POST /documents/ai-generate$"), com.edumerge.quota.QuotaKind.DOC_GEN),
            new AiEndpoint(pattern("^POST /documents/[^/]+/outline/regenerate$"), com.edumerge.quota.QuotaKind.OUTLINE_GEN),
            // ===== 学习诊断 Agent（内部会发起多次模型调用）=====
            new AiEndpoint(pattern("^POST /agent(/plan)?$"), com.edumerge.quota.QuotaKind.AGENT_RUN)
    );

    private static java.util.regex.Pattern pattern(String regex) {
        return java.util.regex.Pattern.compile(regex);
    }

    /** AI 端点规则；{@code kind == null} 表示只过并发闸门、不扣配额 */
    record AiEndpoint(java.util.regex.Pattern pattern, com.edumerge.quota.QuotaKind kind) {
    }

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
        // 顺序：先占全局并发槽，再扣配额。并发被拒时尚未扣配额——系统忙不让用户买单。
        AiConcurrencyGate.Slot slot = null;
        AiEndpoint aiEndpoint = matchAiEndpoint(endpoint);
        if (aiEndpoint != null) {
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
                // kind == null 的端点（如生成取消）只过并发闸门，不扣配额
                if (aiEndpoint.kind() != null) {
                    try {
                        com.edumerge.quota.QuotaResult result =
                                quotaService.consume(userId, aiEndpoint.kind());
                        // 记录本次扣费，供「前置条件不满足」时退还（如用户还没有任何资料）
                        com.edumerge.quota.QuotaChargeContext.markCharged(request, aiEndpoint.kind());
                        if (!result.isUnlimited() && result.credits() > 0) {
                            log.debug("[配额] userId={} kind={} 消耗 {}，今日 {}/{}",
                                    userId, aiEndpoint.kind(), result.credits(),
                                    result.used(), result.limit());
                        }
                    } catch (com.edumerge.quota.QuotaExceededException e) {
                        if (slot != null) slot.release();
                        log.info("[配额] 拒绝: userId={}, endpoint={}, reason={}",
                                userId, endpoint, e.getDetail().get("reason"));
                        sendQuotaExceeded(response, e);
                        return;
                    } catch (RuntimeException e) {
                        if (slot != null) slot.release();
                        throw e;
                    }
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

    /** 该端点是否消耗模型 token（决定是否进入并发闸门与配额扣减） */
    static boolean isAiEndpoint(String endpoint) {
        return matchAiEndpoint(endpoint) != null;
    }

    /** 该端点对应的配额归类；未命中返回 null。kind 为 null 表示不扣配额。 */
    static com.edumerge.quota.QuotaKind quotaKindOf(String endpoint) {
        AiEndpoint matched = matchAiEndpoint(endpoint);
        return matched == null ? null : matched.kind();
    }

    private static AiEndpoint matchAiEndpoint(String endpoint) {
        for (AiEndpoint candidate : AI_ENDPOINTS) {
            if (candidate.pattern().matcher(endpoint).matches()) {
                return candidate;
            }
        }
        return null;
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

    /**
     * 配额/能力墙拒绝：HTTP 402 + 业务码 40201 + 结构化 detail。
     *
     * <p>必须在这里自己写响应——filter 位于 DispatcherServlet 之前，
     * {@code @RestControllerAdvice} 捕获不到它抛出的异常。detail 由
     * {@link com.edumerge.quota.QuotaExceededException} 统一生成，
     * 与业务层抛出的配额异常保持同一份字段定义。
     */
    private void sendQuotaExceeded(HttpServletResponse response,
                                   com.edumerge.quota.QuotaExceededException e) throws IOException {
        response.setStatus(HttpStatus.PAYMENT_REQUIRED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        java.util.LinkedHashMap<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("code", e.getCode());
        body.put("message", e.getMessage());
        body.put("data", e.getDetail());
        objectMapper.writeValue(response.getWriter(), body);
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
