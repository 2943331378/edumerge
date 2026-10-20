package com.edumerge.config;

import com.edumerge.quota.QuotaExceededException;
import com.edumerge.quota.QuotaKind;
import com.edumerge.quota.QuotaResult;
import com.edumerge.quota.QuotaService;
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

import java.time.LocalDateTime;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 限流 / 配额 / 并发门闸测试。
 *
 * <p>锁住三层语义：
 * <ul>
 *   <li>IP 层：拦"打得快"（每分钟窗口，429，属技术性限流）；</li>
 *   <li>配额层：拦"一天烧太多钱"（credits 权重，402 + 40201，属产品语义）；</li>
 *   <li>并发层：保护 2GB 单机不被打爆（429 + Retry-After，且<b>不扣配额</b>）。</li>
 * </ul>
 *
 * <p>v2 关键回归点：一个 HTTP 请求<b>只扣一次</b>配额（v1 的 lecture 会同时扣
 * {@code ai:daily} 与 {@code lecture:quota}），且额度不足时不能"先加后判"导致 used 虚高。
 */
class RateLimitFilterTest {

    private StringRedisTemplate redis;
    private QuotaService quotaService;
    private RateLimitFilter filter;
    private MockHttpServletResponse response;
    private MockFilterChain chain;

    @BeforeEach
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        quotaService = mock(QuotaService.class);
        filter = new RateLimitFilter(redis, quotaService);

        // 默认：额度充足，放行
        when(quotaService.consume(anyLong(), any(QuotaKind.class))).thenAnswer(inv ->
                new QuotaResult(true, inv.getArgument(1), 1, 1, 30, 29,
                        LocalDateTime.now().toLocalDate().plusDays(1).atStartOfDay()));

        response = new MockHttpServletResponse();
        chain = new MockFilterChain();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 让 Redis 限流计数器返回指定计数（IP 窗口） */
    private void stubCounters(long ipCount) {
        Answer<Long> answer = inv -> ipCount;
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

    // ===================== 配额层 =====================

    @Test
    void aiEndpoint_passesWhenQuotaAllows() throws Exception {
        login(7L, "USER");
        stubCounters(1);

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest(), "请求应被放行到下游");
        verify(quotaService).consume(7L, QuotaKind.CHAT);
    }

    @Test
    void quotaExhausted_returns402WithStructuredBody() throws Exception {
        login(7L, "USER");
        stubCounters(1);
        when(quotaService.consume(anyLong(), any(QuotaKind.class)))
                .thenThrow(QuotaExceededException.exhausted(QuotaKind.CHAT, 30, 30,
                        LocalDateTime.now().toLocalDate().plusDays(1).atStartOfDay()));

        filter.doFilter(request("POST", "/api/chat/stream"), response, chain);

        assertEquals(402, response.getStatus(), "配额拒绝必须是 402，不能是 429（429 会被当技术故障重试）");
        String body = response.getContentAsString();
        assertTrue(body.contains("40201"), "业务码必须是 40201: " + body);
        assertTrue(body.contains("QUOTA_EXHAUSTED"), "必须带 reason 供前端区分文案: " + body);
        assertTrue(body.contains("/pricing"), "必须带升级入口: " + body);
        assertNull(chain.getRequest(), "超配额请求不得进入业务");
    }

    @Test
    void featureLocked_returns402WithFeatureReason() throws Exception {
        login(7L, "USER");
        stubCounters(1);
        when(quotaService.consume(anyLong(), any(QuotaKind.class)))
                .thenThrow(QuotaExceededException.featureLocked(QuotaKind.LECTURE_GEN, 30));

        filter.doFilter(request("POST", "/api/lectures/8/stream"), response, chain);

        assertEquals(402, response.getStatus());
        assertTrue(response.getContentAsString().contains("FEATURE_LOCKED"));
        assertNull(chain.getRequest());
    }

    @Test
    void nonAiEndpoint_doesNotConsumeQuota() throws Exception {
        login(7L, "USER");
        stubCounters(1);

        filter.doFilter(request("GET", "/api/documents"), response, chain);

        assertEquals(200, response.getStatus(), "普通查询不应受配额影响");
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void anonymousAiRequest_skipsQuota() throws Exception {
        // 未认证（无 SecurityContext）：跳过配额，交给安全链返回 401
        stubCounters(1);

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(200, response.getStatus());
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void ipLimitStillAppliesFirst() throws Exception {
        login(7L, "USER");
        stubCounters(9_999); // IP 层超限

        filter.doFilter(request("POST", "/api/chat"), response, chain);

        assertEquals(429, response.getStatus());
        assertTrue(response.getContentAsString().contains("请求过于频繁"));
        verify(quotaService, never()).consume(anyLong(), any());
    }

    // ===================== 端点 → 配额归类 =====================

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
    void quotaKind_matchesCostWeight() {
        // 权重差异是定价基础：对话 1、出题 5、讲解 40，不能混为一谈
        assertEquals(QuotaKind.CHAT, RateLimitFilter.quotaKindOf("POST /chat/stream"));
        assertEquals(QuotaKind.QUIZ_GEN, RateLimitFilter.quotaKindOf("POST /quizzes/generate"));
        assertEquals(QuotaKind.CARD_GEN, RateLimitFilter.quotaKindOf("POST /flashcards/generate"));
        assertEquals(QuotaKind.LECTURE_GEN, RateLimitFilter.quotaKindOf("POST /lectures/8/stream"));
        assertEquals(QuotaKind.SLIDE_GEN, RateLimitFilter.quotaKindOf("POST /slides/stream"));
        assertEquals(QuotaKind.EXAM_GEN, RateLimitFilter.quotaKindOf("POST /exam/sessions"));
        assertEquals(QuotaKind.AGENT_RUN, RateLimitFilter.quotaKindOf("POST /agent"));

        // 具体规则优先：大纲(4) 不能被资料生成(15) 吞掉
        assertEquals(QuotaKind.OUTLINE_GEN, RateLimitFilter.quotaKindOf("POST /documents/ai-generate/outline"));
        assertEquals(QuotaKind.DOC_GEN, RateLimitFilter.quotaKindOf("POST /documents/ai-generate"));
        assertEquals(QuotaKind.OUTLINE_GEN, RateLimitFilter.quotaKindOf("POST /documents/12/outline/regenerate"));

        // 取消请求只过并发闸门，不扣额度（isAiEndpoint=true 但 kind=null）
        assertTrue(RateLimitFilter.isAiEndpoint("POST /documents/ai-generate/12/cancel"));
        assertNull(RateLimitFilter.quotaKindOf("POST /documents/ai-generate/12/cancel"));
    }

    @Test
    void cancelEndpoint_doesNotConsumeQuota() throws Exception {
        login(7L, "USER");
        stubCounters(1);

        filter.doFilter(request("POST", "/api/documents/ai-generate/12/cancel"), response, chain);

        assertEquals(200, response.getStatus());
        verify(quotaService, never()).consume(anyLong(), any());
    }

    @Test
    void realSseRoute_consumesExactlyOnce() throws Exception {
        login(7L, "USER");
        stubCounters(1);

        filter.doFilter(request("POST", "/api/chat/v2/stream"), response, chain);

        assertEquals(200, response.getStatus());
        // v1 的 lecture 路径会同时扣 ai:daily 与 lecture:quota；v2 必须只扣一次
        verify(quotaService, times(1)).consume(7L, QuotaKind.CHAT);
    }

    // ===================== 全局 AI 并发保护 =====================

    /** 统计配额扣减次数（并发测试用：只有通过闸门的请求才扣配额） */
    private void countQuotaCalls(AtomicInteger counter) {
        when(quotaService.consume(anyLong(), any(QuotaKind.class))).thenAnswer(inv -> {
            counter.incrementAndGet();
            return new QuotaResult(true, inv.getArgument(1), 1, 1, 30, 29, LocalDateTime.now());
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
    void concurrencyFull_returns429WithRetryAfter_withoutConsumingQuota() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        AtomicInteger consumed = new AtomicInteger();
        stubCounters(1);
        countQuotaCalls(consumed);

        filter.doFilter(request("POST", "/api/chat/v2/stream"), response, asyncChain()); // 占满唯一槽位
        assertEquals(1, filter.aiInFlightRequests());
        assertEquals(1, consumed.get());

        MockHttpServletResponse second = new MockHttpServletResponse();
        filter.doFilter(request("POST", "/api/chat/v2/stream"), second, (req, res) -> {
            throw new AssertionError("并发超限时不得进入业务");
        });

        assertEquals(429, second.getStatus());
        assertEquals("5", second.getHeader("Retry-After"));
        assertTrue(second.getContentAsString().contains("请 5 秒后再试"), second.getContentAsString());
        assertEquals(1, consumed.get(), "并发被拒不得消耗用户额度");
    }

    @Test
    void syncRequest_releasesSlotOnReturn() throws Exception {
        ReflectionTestUtils.setField(filter, "aiMaxConcurrentRequests", 1);
        login(7L, "USER");
        stubCounters(1);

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
        stubCounters(1);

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
        stubCounters(1);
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
        stubCounters(1);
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
        stubCounters(1);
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
        stubCounters(1);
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
        stubCounters(1);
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
        stubCounters(1);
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
        stubCounters(1);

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
        stubCounters(1);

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
        stubCounters(1);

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
        AtomicInteger consumed = new AtomicInteger();
        stubCounters(1);
        countQuotaCalls(consumed);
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
            assertEquals(ok, consumed.get(), "只有通过并发闸门的请求才消耗额度");
            assertEquals(0, filter.aiInFlightRequests());
        } finally {
            pool.shutdownNow();
        }
    }
}
