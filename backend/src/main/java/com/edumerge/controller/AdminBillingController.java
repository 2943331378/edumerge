package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.CreateRedeemCodesRequest;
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

    public AdminBillingController(RedeemService redeemService) {
        this.redeemService = redeemService;
    }

    /** 兑换码列表 */
    @GetMapping("/codes")
    public Result<List<Map<String, Object>>> list(@RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String batchNo,
                                                  @RequestParam(defaultValue = "200") int limit) {
        return Result.success(redeemService.list(status, batchNo, null, limit));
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

    /** 兑换统计 */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        return Result.success(redeemService.stats());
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
