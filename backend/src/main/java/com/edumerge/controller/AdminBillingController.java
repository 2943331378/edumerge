package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.CreateRedeemCodesRequest;
import com.edumerge.quota.EntitlementService;
import com.edumerge.quota.RedeemService;
import com.edumerge.security.SecurityUtils;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端兑换码接口。
 *
 * <p>权限由 SecurityConfig 的 {@code /admin/** → hasRole("ADMIN")} 统一拦截。
 */
@Slf4j
@RestController
@RequestMapping("/admin/billing")
public class AdminBillingController {

    private final RedeemService redeemService;
    private final EntitlementService entitlementService;

    public AdminBillingController(RedeemService redeemService, EntitlementService entitlementService) {
        this.redeemService = redeemService;
        this.entitlementService = entitlementService;
    }

    /** 兑换码列表 */
    @GetMapping("/codes")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String batchNo,
                                                  @RequestParam(defaultValue = "200") int limit) {
        return Result.success(redeemService.list(status, batchNo, limit));
    }

    /** 批量生成兑换码，返回本批码值（前端一次性展示给运营复制） */
    @PostMapping("/codes")
    public Result<Map<String, Object>> create(@Valid @RequestBody CreateRedeemCodesRequest req) {
        LocalDateTime expireAt = parseExpireAt(req.getExpireAt());
        List<String> codes = redeemService.generate(
                req.getCount(),
                req.getPlanCode(),
                req.getDurationDays(),
                req.getMaxUses() == null ? 1 : req.getMaxUses(),
                expireAt,
                req.getNote(),
                SecurityUtils.getCurrentUserId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("count", codes.size());
        data.put("codes", codes);
        data.put("planCode", req.getPlanCode());
        data.put("durationDays", req.getDurationDays());
        return Result.success("已生成 " + codes.size() + " 个兑换码", data);
    }

    /** 启用 / 停用 */
    @PatchMapping("/codes/{id}")
    public Result<Void> updateStatus(@PathVariable Long id, @RequestBody Map<String, String> body) {
        redeemService.updateStatus(id, body == null ? null : body.get("status"));
        return Result.success(null);
    }

    /**
     * 商业化概览：兑换码漏斗 + 付费用户 + 到期预警 + MRR。
     *
     * <p>「有多少人真在用付费档」和「有多少人快没了」是运营每天要盯的两个数；
     * MRR 是折算值（按月卡 30 天口径），不是当月实收——真实收付要对账，等接支付再补。
     */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        Map<String, Object> data = new LinkedHashMap<>(redeemService.stats());
        long totalCodes = toLong(data.get("totalCodes"));
        long redeemRecords = toLong(data.get("redeemRecords"));
        data.put("redeemRate", totalCodes <= 0 ? 0d
                : Math.round(redeemRecords * 1000.0 / totalCodes) / 1000.0);
        data.put("activeProUsers", entitlementService.countActivePaid());
        data.put("expiringWithin7d", entitlementService.countExpiringWithin(7));
        data.put("expiringWithin30d", entitlementService.countExpiringWithin(30));
        // 按标价折算（含赠送/兑换用户）——不是当月实收，实收要等支付与订单表
        data.put("listPriceMrrYuan", entitlementService.monthlyRevenueCent() / 100.0);
        return Result.success(data);
    }

    private static long toLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        return 0L;
    }

    private LocalDateTime parseExpireAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new com.edumerge.common.exception.BusinessException(400,
                    "失效时间格式不正确，应为 2026-12-31T23:59:59 形式");
        }
    }
}
