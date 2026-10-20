package com.edumerge.quota;

import com.edumerge.common.exception.BusinessException;
import com.edumerge.entity.RedeemCode;
import com.edumerge.entity.RedeemRecord;
import com.edumerge.mapper.RedeemCodeMapper;
import com.edumerge.mapper.RedeemRecordMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 兑换码服务测试。
 *
 * <p>锁住的是「钱相关的正确性」：
 * <ul>
 *   <li>码只能用一次（重复兑换要拦住，不能靠前端）</li>
 *   <li>用完的码不能再兑（并发抢完后 tryConsume 返回 0 必须报错，不能继续发权益）</li>
 *   <li>用户输入的大小写/空格/横线差异不影响兑换</li>
 *   <li>码值不含易混淆字符（0/O/1/I/L），否则运营口述发放会出错</li>
 * </ul>
 */
class RedeemServiceTest {

    private RedeemCodeMapper codeMapper;
    private RedeemRecordMapper recordMapper;
    private EntitlementService entitlementService;
    private com.edumerge.mapper.PlanMapper planMapper;
    private RedeemService service;

    @BeforeEach
    void setUp() {
        codeMapper = mock(RedeemCodeMapper.class);
        recordMapper = mock(RedeemRecordMapper.class);
        entitlementService = mock(EntitlementService.class);
        planMapper = mock(com.edumerge.mapper.PlanMapper.class);
        service = new RedeemService(codeMapper, recordMapper, entitlementService, planMapper);
    }

    private com.edumerge.entity.Plan plan(String code) {
        return com.edumerge.entity.Plan.builder()
                .code(code)
                .name("进阶 Pro")
                .priceCent(6900)
                .durationDays(90)
                .dailyCredits(200)
                .maxDocs(50)
                .status("ACTIVE")
                .build();
    }

    private RedeemCode activeCode(int used, int max) {
        return RedeemCode.builder()
                .id(1L)
                .code("EM-ABCD-EFGH")
                .planCode("PRO_QUARTER")
                .durationDays(60)
                .maxUses(max)
                .usedCount(used)
                .status("ACTIVE")
                .build();
    }

    // ===== 生成 =====

    @Test
    void generate_producesRequestedCountWithReadableFormat() {
        when(planMapper.selectOne(any())).thenReturn(plan("PRO_QUARTER"));
        when(codeMapper.insert(any(RedeemCode.class))).thenReturn(1);

        List<String> codes = service.generate(5, "PRO_QUARTER", 60, 1, null, "内测群", 1L);

        assertEquals(5, codes.size());
        for (String code : codes) {
            assertTrue(code.matches("^EM-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$"),
                    "码格式应为 EM-XXXX-XXXX 且不含易混淆字符: " + code);
        }
        assertEquals(5, codes.stream().distinct().count(), "同批内不应重复");
    }

    @Test
    void generate_rejectsOutOfRangeCount() {
        assertThrows(BusinessException.class,
                () -> service.generate(0, "PRO_QUARTER", 60, 1, null, null, 1L));
        assertThrows(BusinessException.class,
                () -> service.generate(501, "PRO_QUARTER", 60, 1, null, null, 1L));
    }

    @Test
    void generate_rejectsNonPositiveDays() {
        assertThrows(BusinessException.class,
                () -> service.generate(1, "PRO_QUARTER", 0, 1, null, null, 1L));
    }

    @Test
    void generate_rejectsUnknownPlan() {
        when(planMapper.selectOne(any())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.generate(1, "PRO_NOT_EXIST", 60, 1, null, null, 1L));

        assertTrue(ex.getMessage().contains("套餐不存在"));
        verify(codeMapper, never()).insert(any(RedeemCode.class));
    }

    @Test
    void generate_rejectsFreePlan() {
        when(planMapper.selectOne(any())).thenReturn(plan("FREE"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.generate(1, "FREE", 60, 1, null, null, 1L));

        assertTrue(ex.getMessage().contains("免费档"));
        verify(codeMapper, never()).insert(any(RedeemCode.class));
    }

    // ===== 兑换 =====

    @Test
    void redeem_success_grantsAndRecords() {
        when(codeMapper.selectOne(any())).thenReturn(activeCode(0, 1));
        when(recordMapper.selectCount(any())).thenReturn(0L);
        when(codeMapper.tryConsume(anyString(), any(LocalDateTime.class))).thenReturn(1);
        LocalDateTime until = LocalDateTime.now().plusDays(60);
        when(entitlementService.grant(eq(7L), eq("PRO_QUARTER"), eq(60), eq("REDEEM"))).thenReturn(until);

        Map<String, Object> result = service.redeem(7L, "EM-ABCD-EFGH");

        assertEquals("PRO_QUARTER", result.get("planCode"));
        assertEquals(60, result.get("grantedDays"));
        assertEquals(until.toString(), result.get("expireAt"));
        verify(recordMapper).insert(any(RedeemRecord.class));
    }

    @Test
    void redeem_normalizesLowercaseAndSpaces() {
        when(codeMapper.selectOne(any())).thenReturn(activeCode(0, 1));
        when(recordMapper.selectCount(any())).thenReturn(0L);
        when(codeMapper.tryConsume(anyString(), any(LocalDateTime.class))).thenReturn(1);
        when(entitlementService.grant(anyLong(), anyString(), anyInt(), anyString()))
                .thenReturn(LocalDateTime.now().plusDays(60));

        // 小写 + 空格 + 无横线，都应归一化成存储形态
        service.redeem(7L, "em abcd efgh");

        verify(codeMapper).tryConsume(eq("EM-ABCD-EFGH"), any(LocalDateTime.class));
    }

    @Test
    void redeem_unknownCode_throws() {
        when(codeMapper.selectOne(any())).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeem(7L, "EM-ZZZZ-ZZZZ"));
        assertTrue(ex.getMessage().contains("不存在"));
        verify(codeMapper, never()).tryConsume(anyString(), any());
    }

    @Test
    void redeem_disabledCode_throws() {
        RedeemCode rc = activeCode(0, 1);
        rc.setStatus("DISABLED");
        when(codeMapper.selectOne(any())).thenReturn(rc);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeem(7L, "EM-ABCD-EFGH"));
        assertTrue(ex.getMessage().contains("停用"));
    }

    @Test
    void redeem_expiredCode_throws() {
        RedeemCode rc = activeCode(0, 1);
        rc.setExpireAt(LocalDateTime.now().minusDays(1));
        when(codeMapper.selectOne(any())).thenReturn(rc);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeem(7L, "EM-ABCD-EFGH"));
        assertTrue(ex.getMessage().contains("过期"));
    }

    @Test
    void redeem_usedUpCode_throws() {
        when(codeMapper.selectOne(any())).thenReturn(activeCode(1, 1));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeem(7L, "EM-ABCD-EFGH"));
        assertTrue(ex.getMessage().contains("兑换完"));
    }

    @Test
    void redeem_sameUserTwice_throws_andDoesNotGrantAgain() {
        when(codeMapper.selectOne(any())).thenReturn(activeCode(0, 10));
        when(recordMapper.selectCount(any())).thenReturn(1L); // 已有兑换记录

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeem(7L, "EM-ABCD-EFGH"));
        assertTrue(ex.getMessage().contains("已兑换过"));
        verify(entitlementService, never()).grant(anyLong(), anyString(), anyInt(), anyString());
    }

    @Test
    void redeem_lostRaceOnConsume_doesNotGrant() {
        // 前提检查都通过，但原子扣次数返回 0 —— 说明刚好被并发抢完
        when(codeMapper.selectOne(any())).thenReturn(activeCode(0, 5));
        when(recordMapper.selectCount(any())).thenReturn(0L);
        when(codeMapper.tryConsume(anyString(), any(LocalDateTime.class))).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.redeem(7L, "EM-ABCD-EFGH"));
        assertTrue(ex.getMessage().contains("抢完") || ex.getMessage().contains("重试"));
        verify(entitlementService, never()).grant(anyLong(), anyString(), anyInt(), anyString());
        verify(recordMapper, never()).insert(any(RedeemRecord.class));
    }

    @Test
    void redeem_blankInput_throwsWithoutTouchingDb() {
        assertThrows(BusinessException.class, () -> service.redeem(7L, "   "));
        verify(codeMapper, never()).selectOne(any());
    }

    // ===== 状态 =====

    @Test
    void updateStatus_rejectsUnknownValue() {
        assertThrows(BusinessException.class, () -> service.updateStatus(1L, "WHATEVER"));
        verify(codeMapper, never()).updateById(any(RedeemCode.class));
    }

    @Test
    void updateStatus_disable_persists() {
        when(codeMapper.updateById(any(RedeemCode.class))).thenReturn(1);
        service.updateStatus(1L, "DISABLED");
        verify(codeMapper, times(1)).updateById(any(RedeemCode.class));
    }
}
