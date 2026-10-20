package com.edumerge.quota;

import com.edumerge.common.exception.BusinessException;
import lombok.Getter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 计量设施不可用（Redis 故障 + {@code fail-open=false}）。
 *
 * <p><b>为什么不复用 {@link QuotaExceededException}</b>：那是<b>产品语义</b>——「你额度用完了 / 该升级了」，
 * 前端会弹付费墙引导用户去定价页。Redis 故障是<b>技术故障</b>，让用户看到付费墙等于把基础设施问题
 * 包装成收费问题：用户会以为要充钱才能用，支持成本陡增。
 *
 * <p>因此这里走 HTTP 503 + {@code reason=QUOTA_UNAVAILABLE}，前端按普通错误呈现（可重试），
 * 监控按 5xx 告警。前端 {@code QUOTA_EXCEEDED_EVENT} 只在 40201 派发，不会误弹付费墙。
 */
@Getter
public class QuotaUnavailableException extends BusinessException {

    public static final int CODE = 50301;
    public static final String REASON = "QUOTA_UNAVAILABLE";

    private final Map<String, Object> detail;

    public QuotaUnavailableException(QuotaKind kind) {
        super(CODE, "暂时无法确认剩余额度，请稍后重试");
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("reason", REASON);
        d.put("kind", kind == null ? null : kind.name());
        this.detail = d;
    }
}
