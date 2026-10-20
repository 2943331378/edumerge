package com.edumerge.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户权益（财务数据，必须落库）。
 *
 * <p>v1 把用户额度写在 Redis（{@code lecture:quota:limit:user:*}），清库/换实例即丢，
 * 且无法表达"Pro 到 2027-03-01"这类时间语义。本表是权益的唯一事实来源，Redis 仅做 60s 缓存。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("user_entitlements")
public class UserEntitlement {

    /** 一人一条，user_id 即主键（INPUT：由业务显式指定，禁止 MP 生成雪花 ID） */
    @TableId(type = com.baomidou.mybatisplus.annotation.IdType.INPUT)
    private Long userId;

    /** FREE / PRO_MONTH / PRO_QUARTER / PRO_YEAR / SPRINT_6M */
    private String planCode;

    /** 付费档到期时间；FREE 为 null */
    private LocalDateTime expireAt;

    /** PURCHASE / REDEEM / TRIAL / GIFT / ADMIN */
    private String source;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 是否仍在有效期内（FREE 恒为 true） */
    public boolean isActive(LocalDateTime now) {
        if (planCode == null || "FREE".equalsIgnoreCase(planCode)) {
            return true;
        }
        return expireAt != null && expireAt.isAfter(now);
    }
}
