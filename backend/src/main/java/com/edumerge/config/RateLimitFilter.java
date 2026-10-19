package com.edumerge.config;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.concurrent.ConcurrentHashMap;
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
            // ===== 对话类（SSE 与同步同路径）=====
            java.util.regex.Pattern.compile("^POST /chat$"),
            java.util.regex.Pattern.compile("^POST /chat/v2$"),
            java.util.regex.Pattern.compile("^POST /rag/chat$"),
            // ===== 内容生成 =====
            java.util.regex.Pattern.compile("^POST /quizzes/generate$"),
            java.util.regex.Pattern.compile("^POST /flashcards/generate$"),
            java.util.regex.Pattern.compile("^POST /notes(/generate)?$"),
            java.util.regex.Pattern.compile("^POST /mindmap(/generate)?$"),
            java.util.regex.Pattern.compile("^POST /slides$"),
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
            java.util.regex.Pattern.compile("^POST /agent$")
    );

    /** 用户级 AI 日配额（0 或负数 = 关闭） */
    @org.springframework.beans.factory.annotation.Value("${app.ai.quota.daily-calls:300}")
    private int aiDailyQuota;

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

        // 第二层：AI 端点的用户级自然日配额（防"合法但烧钱"的调用量）
        if (isAiEndpoint(endpoint)) {
            Long userId = currentUserId();
            if (userId != null && !tryAcquireDailyAiQuota(userId)) {
                log.warn("[AI配额] userId={} 今日 AI 调用已达上限 {}: {}", userId, aiDailyQuota, endpoint);
                sendTooManyRequests(response, "今日 AI 生成次数已达上限，请明天再试");
                return;
            }
        }

        filterChain.doFilter(request, response);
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

    record RateLimit(int maxRequests, long windowMs) {}
}
