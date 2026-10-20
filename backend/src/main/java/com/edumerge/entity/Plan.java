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
 * 套餐定义。Phase B 起对外暴露 `/billing/plans`。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("plans")
public class Plan {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** FREE / PRO_MONTH / PRO_QUARTER / PRO_YEAR / SPRINT_6M */
    private String code;

    private String name;

    /** 价格（分）；0 表示免费档 */
    private Integer priceCent;

    /** 有效天数；0 表示免费档无到期 */
    private Integer durationDays;

    /** 每日额度（credits） */
    private Integer dailyCredits;

    /** 活跃文档上限 */
    private Integer maxDocs;

    /** 能力开关 JSON：{"lecture":true,"slides":true} */
    private String entitlementsJson;

    private String status;

    private Integer sortOrder;

    private LocalDateTime createdAt;
}
