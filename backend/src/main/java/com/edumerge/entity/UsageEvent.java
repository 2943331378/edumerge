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
 * AI 成本流水（token 级明细）。
 *
 * <p>这是商城「成本看板」的唯一数据源，也是权重定价的校准依据：
 * 权重是事前预扣的估算单位，本表的 real cost 才是账单事实。
 *
 * <p>故意不加 users 外键：用户注销不应抹掉成本审计记录。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
@TableName("usage_events")
public class UsageEvent {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** QuotaKind 名称：CHAT / QUIZ_GEN / LECTURE_GEN ... */
    private String action;

    private Long docId;

    /** 实际调用的模型名（来自 ChatResponse.metadata().modelName()） */
    private String model;

    private Integer promptTokens;

    private Integer completionTokens;

    /** 成本，百万分之一元（1000000 = ¥1） */
    private Long costMicros;

    /** 本次预扣的权重，用于与实算成本对账 */
    private Integer credits;

    /** OK / FAILED；失败同样消耗 token，必须记录 */
    private String status;

    private LocalDateTime createdAt;
}
