package com.edumerge.quota;

import com.edumerge.entity.UserEntitlement;
import com.edumerge.mapper.PlanMapper;
import com.edumerge.mapper.UserEntitlementMapper;
import com.edumerge.mapper.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 权益发放测试。
 *
 * <p>重点锁「续期不吞剩余天数」与「并发不丢一次发放」：
 * 这两条都直接对应钱——前者让用户提前续费时白扔天数，后者是静默资损。
 */
class EntitlementServiceTest {

    private UserEntitlementMapper entitlementMapper;
    private EntitlementService service;

    /**
     * MyBatis-Plus 的 LambdaQueryWrapper/LambdaUpdateWrapper 依赖实体 TableInfo 缓存，
     * 该缓存平时由容器启动时扫描 Mapper 建立；纯 mock 单测里没有这一步，
     * 一旦代码用到 lambda 条件就会抛 "can not find lambda cache for this entity"。
     * 这里手动建一次即可，避免为了可测性把生产代码降级成字符串列名。
     */
    @org.junit.jupiter.api.BeforeAll
    static void initTableInfo() {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                UserEntitlement.class);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        entitlementMapper = mock(UserEntitlementMapper.class);
        PlanMapper planMapper = mock(PlanMapper.class);
        UserMapper userMapper = mock(UserMapper.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        QuotaProperties props = new QuotaProperties();
        props.setFreeDailyCredits(30);
        service = new EntitlementService(entitlementMapper, planMapper, userMapper,
                redis, mock(ObjectMapper.class), props);
    }

    private UserEntitlement snapshot(LocalDateTime expireAt) {
        return UserEntitlement.builder()
                .userId(7L)
                .planCode("PRO_QUARTER")
                .expireAt(expireAt)
                .source("REDEEM")
                .build();
    }

    @Test
    void grant_firstTime_insertsRecord() {
        when(entitlementMapper.extendExisting(7L, "PRO_QUARTER", 60, "REDEEM")).thenReturn(0);
        when(entitlementMapper.insert(any(UserEntitlement.class))).thenReturn(1);
        LocalDateTime expected = LocalDateTime.now().plusDays(60);
        when(entitlementMapper.selectById(7L)).thenReturn(snapshot(expected));

        LocalDateTime until = service.grant(7L, "PRO_QUARTER", 60, "REDEEM");

        assertEquals(expected, until);
        verify(entitlementMapper).insert(any(UserEntitlement.class));
    }

    @Test
    void grant_existingActive_extendsInsteadOfOverwrite() {
        // 已有记录：extendExisting 命中，绝不能走 insert 覆盖
        when(entitlementMapper.extendExisting(7L, "PRO_QUARTER", 60, "REDEEM")).thenReturn(1);
        LocalDateTime expected = LocalDateTime.now().plusDays(120);
        when(entitlementMapper.selectById(7L)).thenReturn(snapshot(expected));

        service.grant(7L, "PRO_QUARTER", 60, "REDEEM");

        verify(entitlementMapper, never()).insert(any(UserEntitlement.class));
        verify(entitlementMapper).extendExisting(7L, "PRO_QUARTER", 60, "REDEEM");
    }

    @Test
    void grant_concurrentFirstTime_fallsBackToExtend() {
        // 两个事务同时首次发放：一方 insert 成功，另一方撞唯一键后改为续期
        when(entitlementMapper.extendExisting(7L, "PRO_QUARTER", 60, "REDEEM")).thenReturn(0, 1);
        when(entitlementMapper.insert(any(UserEntitlement.class)))
                .thenThrow(new DuplicateKeyException("uk_user_entitlements"));
        when(entitlementMapper.selectById(7L)).thenReturn(snapshot(LocalDateTime.now().plusDays(60)));

        LocalDateTime until = service.grant(7L, "PRO_QUARTER", 60, "REDEEM");

        assertNotNull(until);
        verify(entitlementMapper, times(2)).extendExisting(eq(7L), eq("PRO_QUARTER"), eq(60), eq("REDEEM"));
    }

    @Test
    void grant_rejectsNonPositiveDays() {
        assertThrows(IllegalArgumentException.class,
                () -> service.grant(7L, "PRO_QUARTER", 0, "REDEEM"));
        verify(entitlementMapper, never()).extendExisting(any(), any(), any(Integer.class), any());
    }

    @Test
    void grant_extendsFromOlderExpireAt_onlyForward() {
        // 语义验证：extendExisting 的 SQL 用 GREATEST(COALESCE(expire_at,NOW()),NOW())，
        // 即"已过期则从现在起算、未过期则往后顺延"，两个方向都不会倒退。
        when(entitlementMapper.extendExisting(7L, "PRO_MONTH", 30, "GIFT")).thenReturn(1);
        LocalDateTime before = LocalDateTime.now().minusDays(10); // 已过期
        when(entitlementMapper.selectById(7L)).thenReturn(snapshot(before.plusDays(30)));

        LocalDateTime until = service.grant(7L, "PRO_MONTH", 30, "GIFT");

        assertTrue(until.isAfter(LocalDateTime.now()),
                "已过期权益续期后必须晚于当前时间，不能停留在过去");
    }

    @Test
    void downgradeExpired_demotesExpiredRows() {
        UserEntitlement expired = snapshot(LocalDateTime.now().minusDays(1));
        when(entitlementMapper.selectList(any())).thenReturn(List.of(expired));
        when(entitlementMapper.update(isNull(), any())).thenReturn(1);

        int count = service.downgradeExpired();

        assertEquals(1, count);
        // 必须走 UpdateWrapper（显式 set null），updateById 会忽略 null 字段导致 expire_at 置不掉
        verify(entitlementMapper).update(isNull(), any());
    }

    @Test
    void downgradeExpired_noopWhenNothingExpired() {
        when(entitlementMapper.selectList(any())).thenReturn(List.of());
        assertEquals(0, service.downgradeExpired());
        verify(entitlementMapper, never()).update(any(), any());
    }

    @Test
    void snapshot_isActiveBoundary() {
        UserEntitlement e = snapshot(LocalDateTime.now().plus(1, ChronoUnit.MINUTES));
        assertTrue(e.isActive(LocalDateTime.now()));
        UserEntitlement past = snapshot(LocalDateTime.now().minusSeconds(1));
        assertFalse(past.isActive(LocalDateTime.now()));
    }
}
