package com.edumerge.config;

import com.edumerge.security.AuthUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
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
        // 真实存在的 AI 端点必须命中
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /chat/v2"), "导师对话实际挂在 /chat/v2");
        assertTrue(RateLimitFilter.isAiEndpoint("POST /notes"), "笔记 SSE 与 /notes/generate 同前缀");
        assertTrue(RateLimitFilter.isAiEndpoint("POST /notes/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /mindmap"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /slides"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /lectures/draft"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /lectures/8/scene/2/regenerate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /documents/ai-generate/outline"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /documents/12/outline/regenerate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /exam/documents/12/sections/s1/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /exam/sessions"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /knowledge-graph/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /study-plan/generate"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /flownote/extract"));
        assertTrue(RateLimitFilter.isAiEndpoint("POST /rag/chat"));

        // 非 AI 端点不得被误伤（否则上传/查询也会吃配额）
        assertFalse(RateLimitFilter.isAiEndpoint("POST /documents/upload"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /documents/12/retry"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /exam/sessions/5/submit"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /quizzes/attempts"));
        assertFalse(RateLimitFilter.isAiEndpoint("GET /chat/v2/context"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /folders"));
        assertFalse(RateLimitFilter.isAiEndpoint("POST /auth/login"));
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
