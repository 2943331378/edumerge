package com.edumerge.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 批量生成兑换码请求。
 */
@Data
public class CreateRedeemCodesRequest {

    /** 授予的套餐，如 PRO_QUARTER */
    @NotBlank(message = "planCode 不能为空")
    private String planCode;

    /** 每次兑换赠送天数 */
    @NotNull(message = "durationDays 不能为空")
    @Min(value = 1, message = "赠送天数至少 1 天")
    @Max(value = 3650, message = "赠送天数最多 3650 天")
    private Integer durationDays;

    /** 本批生成数量 */
    @NotNull(message = "count 不能为空")
    @Min(value = 1, message = "至少生成 1 个")
    @Max(value = 500, message = "单批最多 500 个")
    private Integer count;

    /** 每码可用次数，默认 1 */
    @Min(value = 1, message = "可用次数至少 1")
    @Max(value = 1000, message = "可用次数最多 1000")
    private Integer maxUses = 1;

    /** 码失效时间（ISO-8601 local datetime，如 2026-12-31T23:59:59）；空 = 永久 */
    private String expireAt;

    private String note;
}
