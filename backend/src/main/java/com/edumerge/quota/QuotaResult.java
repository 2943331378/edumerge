package com.edumerge.quota;

import java.time.LocalDateTime;

/**
 * 一次配额操作的结果。
 *
 * @param allowed   是否放行
 * @param kind      动作类型
 * @param credits   本次消耗（拒绝时为 0）
 * @param used      今日已用（含本次）
 * @param limit     今日额度
 * @param remaining 剩余（unlimited 时为 -1）
 * @param resetAt   额度重置时间（次日零点）
 */
public record QuotaResult(
        boolean allowed,
        QuotaKind kind,
        int credits,
        int used,
        int limit,
        int remaining,
        LocalDateTime resetAt
) {

    public static QuotaResult unlimited(QuotaKind kind) {
        return new QuotaResult(true, kind, 0, 0, -1, -1,
                LocalDateTime.now().toLocalDate().plusDays(1).atStartOfDay());
    }

    public boolean isUnlimited() {
        return limit < 0;
    }
}
