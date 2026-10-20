package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.quota.EntitlementService;
import com.edumerge.quota.PlanSnapshot;
import com.edumerge.quota.QuotaKind;
import com.edumerge.quota.QuotaProperties;
import com.edumerge.quota.QuotaResult;
import com.edumerge.quota.QuotaService;
import com.edumerge.security.SecurityUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 用户侧额度与权益查询。
 *
 * <p>前端的「今日剩余」胶囊、付费墙文案、结账页权益对比都从这里取数。
 * 返回的 {@code weights} 让前端能提示「本次将消耗 N 额度」——比暴露 token 更可理解。
 */
@RestController
@RequestMapping("/quota")
public class QuotaController {

    private final QuotaService quotaService;
    private final EntitlementService entitlementService;
    private final QuotaProperties props;

    public QuotaController(QuotaService quotaService,
                           EntitlementService entitlementService,
                           QuotaProperties props) {
        this.quotaService = quotaService;
        this.entitlementService = entitlementService;
        this.props = props;
    }

    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Long userId = SecurityUtils.getCurrentUserId();
        PlanSnapshot plan = entitlementService.get(userId);
        QuotaResult quota = quotaService.peek(userId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("planCode", plan.planCode());
        data.put("expireAt", plan.expireAt() == null ? null : plan.expireAt().toString());
        data.put("used", quota.used());
        data.put("limit", quota.limit());
        data.put("remaining", quota.remaining());
        data.put("resetAt", quota.resetAt() == null ? null : quota.resetAt().toString());
        data.put("unlimited", plan.unlimited());
        data.put("features", plan.features());

        Map<String, Integer> weights = new LinkedHashMap<>();
        for (QuotaKind kind : QuotaKind.values()) {
            if (kind == QuotaKind.UNKNOWN) continue;
            weights.put(kind.name(), props.weightOf(kind));
        }
        data.put("weights", weights);
        return Result.success(data);
    }
}
