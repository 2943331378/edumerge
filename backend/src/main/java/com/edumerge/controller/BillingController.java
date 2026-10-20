package com.edumerge.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.common.result.Result;
import com.edumerge.entity.Plan;
import com.edumerge.mapper.PlanMapper;
import com.edumerge.quota.DocumentQuotaGuard;
import com.edumerge.quota.EntitlementService;
import com.edumerge.quota.PlanSnapshot;
import com.edumerge.quota.QuotaResult;
import com.edumerge.quota.QuotaService;
import com.edumerge.quota.RedeemService;
import com.edumerge.security.SecurityUtils;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 计费接口（Phase B：套餐展示 + 兑换码）。
 *
 * <p>支付通道尚未接入——当前阶段的目标是用兑换码验证付费意愿，
 * 因此这里没有任何下单/回调接口。
 */
@RestController
@RequestMapping("/billing")
public class BillingController {

    private final PlanMapper planMapper;
    private final EntitlementService entitlementService;
    private final RedeemService redeemService;
    private final QuotaService quotaService;
    private final DocumentQuotaGuard documentQuotaGuard;

    public BillingController(PlanMapper planMapper,
                             EntitlementService entitlementService,
                             RedeemService redeemService,
                             QuotaService quotaService,
                             DocumentQuotaGuard documentQuotaGuard) {
        this.planMapper = planMapper;
        this.entitlementService = entitlementService;
        this.redeemService = redeemService;
        this.quotaService = quotaService;
        this.documentQuotaGuard = documentQuotaGuard;
    }

    /** 套餐列表（定价页用，公开可读） */
    @GetMapping("/plans")
    public Result<List<Map<String, Object>>> plans() {
        List<Plan> plans = planMapper.selectList(new LambdaQueryWrapper<Plan>()
                .eq(Plan::getStatus, "ACTIVE")
                .orderByAsc(Plan::getSortOrder));
        List<Map<String, Object>> result = new ArrayList<>(plans.size());
        for (Plan p : plans) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", p.getCode());
            item.put("name", p.getName());
            item.put("priceCent", p.getPriceCent());
            item.put("durationDays", p.getDurationDays());
            item.put("dailyCredits", p.getDailyCredits());
            item.put("maxDocs", p.getMaxDocs());
            item.put("entitlementsJson", p.getEntitlementsJson());
            result.add(item);
        }
        return Result.success(result);
    }

    /**
     * 我的权益（档位 + 到期日 + 能力 + 今日额度 + 容量用量）。
     *
     * <p>额度与容量一次返回，避免前端为了一张"当前用量"卡片发三个请求；
     * 定价页、个人中心、付费墙都读这一个接口。
     */
    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Long userId = SecurityUtils.getCurrentUserId();
        PlanSnapshot plan = entitlementService.get(userId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("planCode", plan.planCode());
        data.put("expireAt", plan.expireAt() == null ? null : plan.expireAt().toString());
        data.put("dailyCredits", plan.dailyCredits());
        data.put("maxDocs", plan.maxDocs());
        data.put("features", plan.features());
        data.put("unlimited", plan.unlimited());

        QuotaResult quota = quotaService.peek(userId);
        Map<String, Object> quotaView = new LinkedHashMap<>();
        quotaView.put("used", quota.used());
        quotaView.put("limit", quota.limit());
        quotaView.put("remaining", quota.remaining());
        quotaView.put("resetAt", quota.resetAt() == null ? null : quota.resetAt().toString());
        quotaView.put("softCapApplied", quotaService.softCapped(userId));
        data.put("quota", quotaView);

        DocumentQuotaGuard.Capacity capacity = documentQuotaGuard.capacityOf(userId);
        Map<String, Object> docView = new LinkedHashMap<>();
        docView.put("used", capacity.used());
        docView.put("limit", capacity.limit());
        docView.put("unlimited", capacity.unlimited());
        data.put("docUsage", docView);

        return Result.success(data);
    }

    /** 兑换码兑换 */
    @PostMapping("/redeem")
    public Result<Map<String, Object>> redeem(@RequestBody Map<String, String> body) {
        Long userId = SecurityUtils.getCurrentUserId();
        return Result.success(redeemService.redeem(userId, body == null ? null : body.get("code")));
    }
}
