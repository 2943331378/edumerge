package com.edumerge.quota;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配额服务核心语义测试。
 *
 * <p>这里锁住的是 v1 踩过的坑：
 * <ul>
 *   <li><b>超限不得虚高</b>：v1 先 INCR 再判断，第 6 次被拒时计数已变成 6，
 *       用户和管理端看到的 used 永远偏大。v2 由 Lua 原子「检查 + 扣减」，拒绝时不动计数。</li>
 *   <li><b>能力墙</b>：Free 的讲解文稿必须被拦住（重成本能力），而不是"额度扣完才拦"。</li>
 *   <li><b>ADMIN 豁免</b>：管理员不受 C 端配额影响。</li>
 *   <li><b>Redis 故障</b>：按 fail-open 决策，不能把全站打挂。</li>
 * </ul>
 */
class QuotaServiceTest {

    private StringRedisTemplate redis;
    private ValueOperations<String, String> ops;
    private EntitlementService entitlementService;
    private QuotaProperties props;
    private QuotaService quotaService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        entitlementService = mock(EntitlementService.class);
        props = new QuotaProperties();
        props.setEnabled(true);
        props.setFreeDailyCredits(30);
        props.setProDailyCredits(200);
        props.setHardCapYuan(10);
        props.setSoftCapYuan(3);
        props.setFailOpen(true);

        when(entitlementService.get(anyLong())).thenReturn(freeUser());

        quotaService = new QuotaService(redis, props, entitlementService);
    }

    private PlanSnapshot freeUser() {
        return new PlanSnapshot("FREE", null, 30, 8, Set.of("exam", "essay"), false);
    }

    private PlanSnapshot proUser() {
        return new PlanSnapshot("PRO_MONTH", null, 200, 50,
                Set.of("lecture", "slides", "exam", "essay"), false);
    }

    private void stubLuaReturn(Long value) {
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any())).thenReturn(value);
    }

    @Test
    void consume_withinQuota_returnsRemaining() {
        stubLuaReturn(6L); // 扣减后今日已用 6

        QuotaResult result = quotaService.consume(1L, QuotaKind.QUIZ_GEN);

        assertTrue(result.allowed());
        assertEquals(6, result.used());
        assertEquals(30, result.limit());
        assertEquals(24, result.remaining());
        assertEquals(5, QuotaKind.QUIZ_GEN.defaultWeight());
    }

    @Test
    void consume_overQuota_throws40201() {
        // Lua 拒绝时返回 -(used+1)：假设已用 30，则返回 -31
        stubLuaReturn(-31L);

        QuotaExceededException ex = assertThrows(QuotaExceededException.class,
                () -> quotaService.consume(1L, QuotaKind.QUIZ_GEN));

        assertEquals(40201, ex.getCode());
        assertEquals("QUOTA_EXHAUSTED", ex.getDetail().get("reason"));
        assertEquals(30, ex.getDetail().get("used"));
        assertEquals(0, ex.getDetail().get("remaining"));
        assertEquals("/pricing", ex.getDetail().get("upgradeUrl"));
        // 拒绝路径只发一次 Lua（脚本内部 if 分支不执行 INCRBY，故计数不会被污染）；
        // 绝不能在这里补一次"回滚"写操作——那正是 v1 并发下反向少扣的来源。
        verify(redis, times(1)).execute(any(RedisScript.class), anyList(), any(), any(), any());
        verify(ops, never()).decrement(anyString(), anyLong());
    }

    @Test
    void freeUser_lectureIsLocked_byFeatureNotByQuota() {
        // 能力墙优先于额度判断：连 Redis 都不该碰
        QuotaExceededException ex = assertThrows(QuotaExceededException.class,
                () -> quotaService.consume(1L, QuotaKind.LECTURE_GEN));

        assertEquals("FEATURE_LOCKED", ex.getDetail().get("reason"));
        assertTrue(ex.getMessage().contains("讲解文稿"));
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(), any(), any());
    }

    @Test
    void freeUser_slidesIsLocked() {
        QuotaExceededException ex = assertThrows(QuotaExceededException.class,
                () -> quotaService.consume(1L, QuotaKind.SLIDE_GEN));
        assertEquals("FEATURE_LOCKED", ex.getDetail().get("reason"));
    }

    @Test
    void proUser_canUseLecture() {
        when(entitlementService.get(anyLong())).thenReturn(proUser());
        stubLuaReturn(40L);

        QuotaResult result = quotaService.consume(2L, QuotaKind.LECTURE_GEN);

        assertTrue(result.allowed());
        assertEquals(200, result.limit());
        assertEquals(160, result.remaining());
    }

    @Test
    void admin_isUnlimited_andSkipsRedis() {
        when(entitlementService.get(anyLong())).thenReturn(PlanSnapshot.admin());

        QuotaResult result = quotaService.consume(9L, QuotaKind.LECTURE_GEN);

        assertTrue(result.allowed());
        assertTrue(result.isUnlimited());
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(), any(), any());
    }

    @Test
    void redisDown_failOpen_passesWithFullLimit() {
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RuntimeException("connection refused"));

        QuotaResult result = quotaService.consume(1L, QuotaKind.CHAT);

        assertTrue(result.allowed(), "fail-open 时可用性优先");
        assertEquals(30, result.remaining());
    }

    @Test
    void redisDown_failClosed_rejectsWith503Semantics() {
        props.setFailOpen(false);
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RuntimeException("connection refused"));

        // 503 而不是 402：基础设施故障不能被包装成"该充值了"
        QuotaUnavailableException ex = assertThrows(QuotaUnavailableException.class,
                () -> quotaService.consume(1L, QuotaKind.CHAT));
        assertEquals(50301, ex.getCode());
        assertEquals("QUOTA_UNAVAILABLE", ex.getDetail().get("reason"));
    }

    @Test
    void redisDown_failOpen_isCountedForObservability() {
        when(redis.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RuntimeException("connection refused"));

        quotaService.consume(1L, QuotaKind.CHAT);
        quotaService.consume(1L, QuotaKind.CHAT);

        assertEquals(2L, quotaService.failOpenCount(), "绕过计费必须可观测，不能静默");
    }

    @Test
    void softCap_halvesLimitWhenYesterdayCostExceeded() {
        // 昨日花费 ¥4（软顶 ¥3）→ 今日额度 30 打五折 = 15
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:cost:"))).thenReturn("4000000");
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:limit:"))).thenReturn(null);
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:credits:"))).thenReturn("5");

        QuotaResult result = quotaService.peek(1L);

        assertEquals(15, result.limit());
        assertEquals(10, result.remaining());
        assertTrue(quotaService.softCapped(1L));
    }

    @Test
    void softCap_notAppliedWhenYesterdayCheap() {
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:cost:"))).thenReturn("1000000");
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:limit:"))).thenReturn(null);
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:credits:"))).thenReturn("5");

        assertEquals(30, quotaService.peek(1L).limit());
        assertFalse(quotaService.softCapped(1L));
    }

    @Test
    void softCap_doesNotShrinkManualOverride() {
        // 运营手动覆盖到 60 后，软顶不应让它变成 30（否则"调了没生效"）
        when(entitlementService.get(anyLong())).thenReturn(proUser());
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:cost:"))).thenReturn("9000000");
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:limit:"))).thenReturn("60");

        QuotaResult result = quotaService.peek(1L);

        assertEquals(60, result.limit());
    }

    @Test
    void hardCap_blocksEvenWhenCreditsRemain() {
        // 今日已花 ¥12，超过硬顶 ¥10；额度字段仍充足也不能放行
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:cost:"))).thenReturn("12000000");
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:limit:"))).thenReturn(null);

        QuotaExceededException ex = assertThrows(QuotaExceededException.class,
                () -> quotaService.consume(1L, QuotaKind.CHAT));
        assertEquals("COST_CAP", ex.getDetail().get("reason"));
    }

    @Test
    void peek_isReadOnly() {
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:credits:"))).thenReturn("12");
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:limit:"))).thenReturn(null);

        QuotaResult result = quotaService.peek(1L);

        assertEquals(12, result.used());
        assertEquals(30, result.limit());
        assertEquals(18, result.remaining());
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(), any(), any());
    }

    @Test
    void overrideLimit_raisesLimitForProUser() {
        when(entitlementService.get(anyLong())).thenReturn(proUser());
        when(ops.get(org.mockito.ArgumentMatchers.startsWith("quota:limit:"))).thenReturn("500");
        stubLuaReturn(140L);

        QuotaResult result = quotaService.consume(1L, QuotaKind.LECTURE_GEN);

        assertTrue(result.allowed());
        assertEquals(500, result.limit(), "管理员覆盖值优先于套餐额度");
        assertEquals(360, result.remaining());
    }

    @Test
    void overrideLimit_writesWithTtl() {
        quotaService.overrideLimit(1L, 300);
        verify(ops).set(eq("quota:limit:user:1"), eq("300"), eq(30L), eq(TimeUnit.DAYS));
    }

    @Test
    void overrideLimit_zero_clearsOverride() {
        quotaService.overrideLimit(1L, 0);
        verify(redis).delete("quota:limit:user:1");
    }

    @Test
    void quotaDisabled_neverBlocks() {
        props.setEnabled(false);
        QuotaResult result = quotaService.consume(1L, QuotaKind.LECTURE_GEN);
        assertTrue(result.allowed());
        verify(redis, never()).execute(any(RedisScript.class), anyList(), any(), any(), any());
    }
}
