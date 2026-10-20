package com.edumerge.controller;

import com.edumerge.common.result.Result;
import com.edumerge.dto.UpdateLectureQuotaRequest;
import com.edumerge.quota.QuotaAdminService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 管理端用户额度管理。
 *
 * <p><b>路径保留 {@code /admin/lectures/quota} 是为兼容既有前端</b>，语义已升级：
 * v1 调的是「每人每天可生成几次讲解文稿」，v2 调的是「每人每天多少 credits」——
 * 讲解只是其中一个扣减项（默认权重 40）。Phase B 会迁移到 {@code /admin/billing}。
 */
@Slf4j
@RestController
@RequestMapping("/admin/lectures/quota")
public class AdminLectureQuotaController {

    private final QuotaAdminService quotaAdminService;

    public AdminLectureQuotaController(QuotaAdminService quotaAdminService) {
        this.quotaAdminService = quotaAdminService;
    }

    @GetMapping
    public Result<List<Map<String, Object>>> list() {
        return Result.success(quotaAdminService.listUserQuotas());
    }

    @PutMapping("/{userId}")
    public Result<List<Map<String, Object>>> update(@PathVariable Long userId,
                                                    @Valid @RequestBody UpdateLectureQuotaRequest req) {
        quotaAdminService.updateLimit(userId, req.getLimit());
        return Result.success(quotaAdminService.listUserQuotas());
    }
}
