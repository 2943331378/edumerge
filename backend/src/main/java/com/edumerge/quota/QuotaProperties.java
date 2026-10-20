package com.edumerge.quota;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 配额与成本配置（{@code app.quota.*}）。
 *
 * <p>所有数字都可运行时通过环境变量/配置覆盖——模型价格波动频繁，
 * 硬编码权重会让定价在模型降价后失去经济含义。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.quota")
public class QuotaProperties {

    /** 总开关；关闭后不扣配额（仍记成本流水），用于排障与压测 */
    private boolean enabled = true;

    /** Free 档每日 credits */
    private int freeDailyCredits = 30;

    /** Pro 档每日 credits */
    private int proDailyCredits = 200;

    /** 单人单日成本软顶（元）：触发后「次日额度」打折，不即时阻断 */
    private double softCapYuan = 3;

    /** 软顶触发后次日额度的系数（0.5 = 打五折） */
    private double softCapRatio = 0.5;

    /** 1 credit 对应的目标成本（元），仅用于管理端「权重校准」把成本折算回额度 */
    private double creditUnitYuan = 0.011;

    /** 单人单日成本硬顶（元）：超出后暂停生成至次日 */
    private double hardCapYuan = 10;

    /** Redis 不可用时是否放行（可用性优先；支付上线后应改为 false） */
    private boolean failOpen = true;

    /** 权重覆盖：QuotaKind 名称 → credits */
    private Map<String, Integer> weights = new HashMap<>();

    /** 取某动作的实际权重（配置优先，缺省用枚举默认值） */
    public int weightOf(QuotaKind kind) {
        Integer configured = weights.get(kind.name());
        return configured != null && configured > 0 ? configured : kind.defaultWeight();
    }
}
