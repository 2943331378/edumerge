package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 兑换码（Phase B 付费验证通道）。
 *
 * <p>为什么先兑换码而不是支付：微信支付商户号需要营业执照，个人主体开不了；
 * 兑换码能在零资质下验证「有人愿意付钱」，且不需要回调验签、对账、退款。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("redeem_codes")
public class RedeemCode {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 大写码值，已剔除易混淆字符 */
    private String code;

    /** 兑换后授予的套餐，如 PRO_QUARTER */
    private String planCode;

    /** 赠送天数（与 plans.duration_days 解耦，可按批次定制） */
    private Integer durationDays;

    private Integer maxUses;

    private Integer usedCount;

    /** 码自身失效时间；null = 永久 */
    private LocalDateTime expireAt;

    /** ACTIVE / DISABLED */
    private String status;

    private String batchNo;

    private String note;

    private Long createdBy;

    private LocalDateTime createdAt;
}
