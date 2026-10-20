package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.quota.QuotaAdminService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端成本看板（G1 闸门的验收工具）。
 *
 * <p>权限由 SecurityConfig 的 {@code /admin/** → hasRole("ADMIN")} 统一拦截。
 */
@RestController
@RequestMapping("/admin/usage")
public class AdminUsageController {

    private final QuotaAdminService quotaAdminService;

    public AdminUsageController(QuotaAdminService quotaAdminService) {
        this.quotaAdminService = quotaAdminService;
    }

    /** 成本汇总：总额 / 按品类 / Top20 用户 / 按日趋势 / 埋点健康度 */
    @GetMapping("/summary")
    public Result<Map<String, Object>> summary(@RequestParam(defaultValue = "7") int days) {
        return Result.success(quotaAdminService.costSummary(days));
    }

    /**
     * 权重校准：预扣 credits vs 真实成本。
     *
     * <p>管理端据此决定「调权重」还是「调价格」，不要再靠拍脑袋。
     */
    @GetMapping("/calibration")
    public Result<Map<String, Object>> calibration(@RequestParam(defaultValue = "7") int days) {
        return Result.success(quotaAdminService.calibration(days));
    }
}
