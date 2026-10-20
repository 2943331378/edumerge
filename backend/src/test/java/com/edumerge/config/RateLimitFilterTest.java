package com.edumerge.config;

import com.edumerge.security.AuthUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 限流/AI 配额测试。
 *
 * <p>锁住两层限流的语义：
 * <ul>
 *   <li>IP 层：拦"打得快"（每分钟窗口）；</li>
 *   <li>用户层：拦"一天打几千次"——这是真实的账单风险，合法请求也能烧掉几百块。</li>
 * </ul>
 */
class RateLimitFilterTest {

    private StringRedisTemplate redis;
    private RateLimitFilter filter;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        filter = new RateLimitFilter(redis);
        ReflectionTestUtils.setField(filter, "aiDailyQuota", 3);
        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 让 Redis 计数器按 key 返回指定计数（模拟已用次数） */
    private void stubCounters(long ipCount, long dailyCount) {
        Answer<Long> answer = inv -> {
            List<?> keys = inv.getArgument(1);
            String key = String.valueOf(keys.get(0));
            return key.contains("ai:daily:") ? dailyCount : ipCount;
        };
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenAnswer(answer);
    }

    private MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest req = new MockHttpServletRequest(method, uri);
        req.setRemoteAddr("1.2.3.4");
        req.setAsyncSupported(true);
        return req;
    }

    private void login(long userId, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new AuthUser(userId, "u" + userId, role), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void aiEndpoint_underQuota_passes() throws Exception {
        login(7L, "USER");
        stubCounters(1, 2);

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest(), "请求应被放行到下游");
    }

    @Test
    void aiEndpoint_overDailyQuota_returns429WithClearMessage() throws Exception {
        login(7L, "USER");
        stubCounters(1, 4); // 上限 3，已用 4

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(429, response.getStatus());
        assertTrue(response.getContentAsString().contains("今日 AI 生成次数已达上限"),
                "应给出可理解的配额提示: " + response.getContentAsString());
        assertNull(chain.getRequest(), "超配额请求不得进入业务");
    }

    @Test
    void nonAiEndpoint_doesNotConsumeDailyQuota() throws Exception {
        login(7L, "USER");
        stubCounters(1, 99); // 日配额已耗尽
        MockHttpServletRequest req = request("GET", "/api/documents");

        filter.doFilter(req, response, chain);

        assertEquals(200, response.getStatus(), "普通查询不应受 AI 配额影响");
    }

    @Test
    void anonymousAiRequest_skipsUserQuota() throws Exception {
        // 未认证（无 SecurityContext）：跳过用户级配额，交给安全链返回 401
        stubCounters(1, 99);

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(200, response.getStatus());
    }

    @Test
    void quotaDisabled_neverBlocks() throws Exception {
        ReflectionTestUtils.setField(filter, "aiDailyQuota", 0);
        login(7L, "USER");
        stubCounters(1, 10_000);

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(200, response.getStatus(), "配额置 0 表示关闭");
    }

    @Test
    void ipLimitStillAppliesFirst() throws Exception {
        login(7L, "USER");
        stubCounters(9_999, 1); // IP 层超限

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(429, response.getStatus());
        assertTrue(response.getContentAsString().contains("请求过于频繁"));
    }

    @Test
    void aiEndpointMatching_coversRealRoutes() {
        // 逐条对照 controller 的 @PostMapping（路径相对 /api）
        // 对话：LearningChatController 挂 /chat，TutorChatController 挂 /chat/v2
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat/stream"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat/v2/stream"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat/v2/actions/confirm"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /rag/chat"));
        // 学习诊断 Agent
        assertTrue(RateLimitFilter.isAiEndpoint("POST /agent/plan"));
        // 内容生成
        assertTrue(RateLimitFilter.isAiEndpoint("POST /notes/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /notes/stream"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /mindmap/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /mindmap/stream"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /slides/stream"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /slides/42/retry"), "幻灯片失败重试会重新调模型");
        assertTrue(RateLimitFilter.isAiEndpoint("POST /quizzes/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /flashcards/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /essays/generate-question"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /essays/grade"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /flownote/extract"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /knowledge-graph/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /study-plan/generate"));
        // 讲解文稿
        assertTrue(RateLimitFilter.isAiEndpoint("POST /lectures/draft"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /lectures/8/stream"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /lectures/8/scene/2/regenerate"));
        // 资料生成 / 组卷
        assertTrue(RateLimitFilter.isAiEndpoint("POST /documents/ai-generate/outline"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /documents/12/outline/regenerate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /exam/documents/12/sections/s1/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /exam/sessions"));
        // 老路径兼容
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat/v2"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /agent"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /slides"));

        // 非 AI 端点不得被误伤（否则上传/答题/查询也会吃配额）
        assertFalse(RateLimitFilter.isAiEndpoint("GET /chat/v2/context"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /documents/upload"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /documents/12/retry"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /exam/sessions/5/submit"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /quizzes/attempts"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /slides/42"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /folders"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /auth/login"));
    }

    @Test
    void realSseRoute_throughFilter_consumesOneDailyCall() throws Exception {
        login(7L, "USER");
        AtomicInteger daily = new AtomicInteger();
        stubCountingCounters(1, 0, daily);

        filter.doFilter(request("POST", "/api/chat/v2/stream"), response, chain);

        assertEquals(200, response.getStatus());
        assertEquals(1, daily.get());
    }

    // ===================== 全局 AI 并发保护 =====================

    private void stubCountingCounters(long ipCount, long dailyCount, AtomicInteger dailyCalls) {
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenAnswer(inv -> {
            String key = String.valueOf(((List<?>) inv.getArgument(1)).get(0));
            if (key.contains("ai:daily:")) {
                dailyCalls.incrementAndGet();
                return dailyCount;
            }
            return ipCount;
        });
    }

    private static List<AsyncListener> listenersOf(MockAsyncContext ctx) {
        return ctx.getListeners();
    }

    /** 模拟 SseEmitter：doFilter 返回时业务线程已退出，但异步流仍未结束 */
    private static FilterChain asyncChain() {
        return (req, res) -> req.startAsync();
    }

    @Test
    void concurrencyFull_returns429WithRetryAfter_withoutConsumingDailyQuota() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        AtomicInteger daily = new AtomicInteger();
        stubCountingCounters(1, 0, daily);

        filter.doFilter(request("POST", "/api/chat/v2/stream"), response, asyncChain()); // 占满唯一槽位
        assertEquals(1, filter.aiInFlightRequests());
        assertEquals(1, daily.get());

        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/chat/v2/stream"), second, (req, res) -> {
            throw new AssertionError("并发超限时不得进入业务");
        });

        assertEquals(429, second.getStatus());
        assertEquals("5", second.getHeader("Retry-After"));
        assertTrue(second.getContentAsString().contains("请 5 秒后再试"), second.getContentAsString());
        assertEquals(1, daily.get(), "并发被拒不得消耗日配额");
    }

    @Test
    void syncRequest_releasesSlotOnReturn() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);

        filter.doFilter(request("POST", "/api/chat"), response, new MockFilterChain());
        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/chat"), second, new MockFilterChain());

        assertEquals(200, response.getStatus());
        assertEquals(200, second.getStatus(), "同步请求返回后槽位必须归还");
        assertEquals(0, filter.aiInFlightRequests());
    }

    @Test
    void syncRequest_releasesSlotWhenChainThrows() {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);

        assertThrows(IllegalStateException.class, () -> filter.doFilter(
                request("POST", "/api/chat"), response, (req, res) -> {
                    throw new IllegalStateException("boom");
                }));

        assertEquals(0, filter.aiInFlightRequests(), "业务异常不得泄漏并发槽");
    }

    @Test
    void asyncRequest_holdsSlotUntilAsyncComplete() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);
        MockHttpServletRequest req = request("POST", "/api/chat/v2/stream");

        filter.doFilter(req, response, asyncChain());
        assertEquals(1, filter.aiInFlightRequests(), "SSE 流未结束前必须占槽");

        ((MockAsyncContext) req.getAsyncContext()).complete();
        assertEquals(0, filter.aiInFlightRequests(), "complete 后必须释放");
    }

    @Test
    void asyncTimeout_releasesSlot() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);
        MockHttpServletRequest req = request("POST", "/api/chat/v2/stream");
        filter.doFilter(req, response, asyncChain());
        MockAsyncContext ctx = (MockAsyncContext) req.getAsyncContext();

        for (AsyncListener l : listenersOf(ctx)) {
            l.onTimeout(new AsyncEvent(ctx));
        }

        assertEquals(0, filter.aiInFlightRequests(), "超时必须释放");
    }

    @Test
    void asyncError_releasesSlot() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);
        MockHttpServletRequest req = request("POST", "/api/chat/v2/stream");
        filter.doFilter(req, response, asyncChain());
        MockAsyncContext ctx = (MockAsyncContext) req.getAsyncContext();

        for (AsyncListener l : listenersOf(ctx)) {
            l.onError(new AsyncEvent(ctx, new RuntimeException("client gone")));
        }

        assertEquals(0, filter.aiInFlightRequests(), "异步出错必须释放");
    }

    @Test
    void asyncListener_isIdempotent_noDoubleRelease() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);
        MockHttpServletRequest req = request("POST", "/api/chat/v2/stream");
        filter.doFilter(req, response, asyncChain());
        MockAsyncContext ctx = (MockAsyncContext) req.getAsyncContext();
        List<AsyncListener> listeners = listenersOf(ctx);

        ctx.complete();
        for (AsyncListener l : listeners) {
            l.onTimeout(new AsyncEvent(ctx));
            l.onComplete(new AsyncEvent(ctx));
        }

        assertEquals(0, filter.aiInFlightRequests(), "多路径重复释放不得让计数变负");
    }

    @Test
    void asyncRestart_reregistersListenerOnNewAsyncContext() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);
        MockHttpServletRequest req = request("POST", "/api/chat/v2/stream");
        filter.doFilter(req, response, asyncChain());
        MockAsyncContext first = (MockAsyncContext) req.getAsyncContext();

        // 容器再次 startAsync：旧上下文的 onStartAsync 必须把监听器挂到新上下文上
        MockAsyncContext next = new MockAsyncContext(req, response);
        for (AsyncListener l : listenersOf(first)) {
            l.onStartAsync(new AsyncEvent(next));
        }
        assertEquals(1, listenersOf(next).size(), "新异步上下文必须重新挂载监听器");
        assertEquals(1, filter.aiInFlightRequests(), "重启异步不得提前释放");

        next.complete();
        assertEquals(0, filter.aiInFlightRequests());
    }

    @Test
    void asyncListenerAttachFailure_releasesSlotImmediately() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/chat/v2/stream") {
            @Override
            public AsyncContext getAsyncContext() {
                throw new IllegalStateException("async already completed");
            }
        };
        req.setRemoteAddr("1.2.3.4");
        req.setAsyncSupported(true);

        filter.doFilter(req, response, asyncChain());

        assertEquals(0, filter.aiInFlightRequests(), "注册监听失败不得泄漏槽位");
    }

    @Test
    void concurrencyZero_disablesGate() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 0);
        login(7L, "USER");
        stubCounters(1, 0);

        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/chat/v2/stream"), response, asyncChain());
        filter.doFilter(request("POST", "/api/chat/v2/stream"), second, asyncChain());

        assertEquals(200, response.getStatus());
        assertEquals(200, second.getStatus(), "0 表示关闭并发保护");
        assertEquals(0, filter.aiInFlightRequests());
    }

    @Test
    void anonymousAiRequest_isNotGated() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        stubCounters(1, 0);

        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/chat/v2/stream"), response, asyncChain());
        filter.doFilter(request("POST", "/api/chat/v2/stream"), second, asyncChain());

        assertEquals(200, response.getStatus(), "匿名请求交给安全链，不占并发槽");
        assertEquals(200, second.getStatus());
        assertEquals(0, filter.aiInFlightRequests());
    }

    @Test
    void nonAiRequest_isNotGated() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1, 0);

        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/documents"), response, asyncChain());
        filter.doFilter(request("POST", "/api/exam/sessions/5/submit"), second, asyncChain());

        assertEquals(200, response.getStatus(), "普通查询不占 AI 并发槽");
        assertEquals(200, second.getStatus(), "提交答题不是 AI 调用");
        assertEquals(0, filter.aiInFlightRequests());
    }

    @Test
    void concurrentAiRequests_neverExceedCapacity() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 2);
        AtomicInteger daily = new AtomicInteger();
        stubCountingCounters(1, 0, daily);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        FilterChain slowChain = (req, res) -> {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                active.decrementAndGet();
            }
        };
        int n = 10;
        CyclicBarrier barrier = new CyclicBarrier(n);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    login(7L, "USER");
                    try {
                        MockHttpServletResponse res = new MockHttpServletResponse();
                        barrier.await(5, TimeUnit.SECONDS);
                        filter.doFilter(request("POST", "/api/chat/v2/stream"), res, slowChain);
                        return res.getStatus();
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            int ok = 0;
            int limited = 0;
            for (Future<Integer> f : futures) {
                int status = f.get(10, TimeUnit.SECONDS);
                if (status == 200) {
                    ok++;
                } else if (status == 429) {
                    limited++;
                } else {
                    fail("意外状态码: " + status);
                }
            }
            assertTrue(peak.get() <= 2, "同时执行的业务数不得超过容量 2，实际峰值 " + peak.get());
            assertTrue(limited > 0, "10 个并发打到容量 2 时应有请求被拒");
            assertEquals(ok, daily.get(), "只有通过并发闸门的请求才消耗日配额");
            assertEquals(0, filter.aiInFlightRequests());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void dailyCounterKeyIsPerUserAndPerDay() throws Exception {
        login(42L, "USER");
        AtomicInteger dailyKeySeen = new AtomicInteger();
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenAnswer(inv -> {
            String key = String.valueOf(((List<?>) inv.getArgument(1)).get(0));
            if (key.contains("ai:daily:")) {
                assertTrue(key.contains("ai:daily:42:"), "key 必须按用户隔离: " + key);
                dailyKeySeen.incrementAndGet();
            }
            return 1L;
        });

        filter.doFilter(request("POST", "/api/notes/generate"), response, chain);

        assertEquals(1, dailyKeySeen.get(), "AI 端点应恰好消耗一次日配额");
    }
}
