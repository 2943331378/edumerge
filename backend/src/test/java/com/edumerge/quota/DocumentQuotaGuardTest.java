package com.edumerge.quota;

import com.edumerge.mapper.DocumentMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 容量墙语义测试。
 *
 * <p>锁住三件事：
 * <ol>
 *   <li>免费档在第 9 本时必须被拦住——定价页写了「8 本」，不执行就是虚假承诺；</li>
 *   <li>ADMIN 不查库、不拦（豁免路径要便宜）；</li>
 *   <li>拒绝原因是 DOC_LIMIT 而不是额度耗尽，前端才能给"归档旧讲义"这个正确出口。</li>
 * </ol>
 */
class DocumentQuotaGuardTest {

    private DocumentMapper documentMapper;
    private EntitlementService entitlementService;
    private DocumentQuotaGuard guard;

    @BeforeEach
    void setUp() {
        documentMapper = mock(DocumentMapper.class);
        entitlementService = mock(EntitlementService.class);
        guard = new DocumentQuotaGuard(documentMapper, entitlementService);
    }

    private void stubActiveDocs(long count) {
        when(documentMapper.selectCount(any())).thenReturn(count);
    }

    @Test
    void freeUser_atLimit_isRejectedWithDocLimitReason() {
        when(entitlementService.get(anyLong()))
                .thenReturn(new PlanSnapshot("FREE", null, 30, 8, java.util.Set.of(), false));
        stubActiveDocs(8L);

        QuotaExceededException ex = assertThrows(QuotaExceededException.class,
                () -> guard.assertCanCreate(1L));

        assertEquals("DOC_LIMIT", ex.getDetail().get("reason"));
        assertEquals(8, ex.getDetail().get("maxDocs"));
        assertEquals(40201, ex.getCode());
        assertTrue(ex.getMessage().contains("归档"));
    }

    @Test
    void freeUser_belowLimit_passes() {
        when(entitlementService.get(anyLong()))
                .thenReturn(new PlanSnapshot("FREE", null, 30, 8, java.util.Set.of(), false));
        stubActiveDocs(7L);

        assertDoesNotThrow(() -> guard.assertCanCreate(1L));
    }

    @Test
    void admin_isExempt_andDoesNotTouchDb() {
        when(entitlementService.get(anyLong())).thenReturn(PlanSnapshot.admin());

        assertDoesNotThrow(() -> guard.assertCanCreate(1L));
        verify(documentMapper, never()).selectCount(any());
    }

    @Test
    void capacity_snapshot_reportsUsageAndLimit() {
        when(entitlementService.get(anyLong()))
                .thenReturn(new PlanSnapshot("PRO_MONTH", null, 200, 50, java.util.Set.of("lecture"), false));
        stubActiveDocs(12L);

        DocumentQuotaGuard.Capacity capacity = guard.capacityOf(1L);

        assertEquals(12L, capacity.used());
        assertEquals(50, capacity.limit());
        assertFalse(capacity.unlimited());
    }
}
