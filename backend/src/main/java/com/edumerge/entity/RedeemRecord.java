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
 * 兑换流水（财务对账数据）。
 *
 * <p>{@code (code, user_id)} 唯一索引保证同一用户同一码只能兑一次——
 * 这是幂等的最后一道防线，即使前面并发判断失效也不会重复发放。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("redeem_records")
public class RedeemRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String code;

    private Long userId;

    private String planCode;

    /** 本次赠送天数 */
    private Integer grantedDays;

    /** 兑换后权益到期日（叠加后的结果） */
    private LocalDateTime grantedUntil;

    private LocalDateTime createdAt;
}
