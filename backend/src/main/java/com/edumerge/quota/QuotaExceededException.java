package com.edumerge.quota;

import com.edumerge.common.exception.BusinessException;
import lombok.Getter;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 配额 / 能力墙拒绝（HTTP 402 + 业务码 40201）。
 *
 * <p><b>为什么不是 429</b>：429 的语义是「技术性限流，请稍后重试」，会被前端、
 * 网关、监控统一当故障处理——用户会看到"网络开小差"，或者被前端自动重试。
 * 商业配额需要的是「产品语义」：额度用完 / 需要升级。
 *
 * <p>前端据 {@code data.reason} 区分文案：
 * <ul>
 *   <li>{@code QUOTA_EXHAUSTED} —— 今日额度用完（提供"明天再来"出口）</li>
 *   <li>{@code FEATURE_LOCKED}  —— 该能力需升级（能力墙，如 Free 的讲解文稿）</li>
 *   <li>{@code COST_CAP}        —— 触发公平使用上限（异常用量保护）</li>
 *   <li>{@code DOC_LIMIT}       —— 活跃文档数达套餐上限（需归档/删除旧文档或升级）</li>
 * </ul>
 */
@Getter
public class QuotaExceededException extends BusinessException {

    public static final int CODE = 40201;

    public static final String REASON_EXHAUSTED = "QUOTA_EXHAUSTED";
    public static final String REASON_FEATURE = "FEATURE_LOCKED";
    public static final String REASON_COST_CAP = "COST_CAP";
    public static final String REASON_DOC_LIMIT = "DOC_LIMIT";

    private final Map<String, Object> detail;

    public QuotaExceededException(String reason, String message, QuotaKind kind,
                                  int used, int limit, java.time.LocalDateTime resetAt) {
        super(CODE, message);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("reason", reason);
        d.put("kind", kind == null ? null : kind.name());
        d.put("used", used);
        d.put("limit", limit);
        d.put("remaining", Math.max(0, limit - used));
        d.put("resetAt", resetAt == null ? null : resetAt.toString());
        d.put("upgradeUrl", "/pricing");
        this.detail = d;
    }

    /** 额度耗尽 */
    public static QuotaExceededException exhausted(QuotaKind kind, int used, int limit,
                                                   java.time.LocalDateTime resetAt) {
        return exhausted(kind, used, limit, resetAt, false);
    }

    /**
     * 额度耗尽（区分是否因「昨日用量过高」被减半）。
     *
     * <p>减半是公平使用策略，用户有权知道自己的额度为什么比别人少——
     * 不解释的"你的额度用完了"会被理解成系统算错账。
     */
    public static QuotaExceededException exhausted(QuotaKind kind, int used, int limit,
                                                   java.time.LocalDateTime resetAt, boolean softCapped) {
        QuotaExceededException ex = new QuotaExceededException(REASON_EXHAUSTED,
                softCapped
                        ? "今日额度已用完（昨日用量较高，今日额度已按公平使用规则调整）"
                        : "今日额度已用完，已生成内容仍可继续复习",
                kind, used, limit, resetAt);
        if (softCapped) {
            ex.detail.put("softCapApplied", true);
        }
        return ex;
    }

    /** 能力墙 */
    public static QuotaExceededException featureLocked(QuotaKind kind, int limit) {
        String feature = kind == QuotaKind.LECTURE_GEN ? "讲解文稿" : "演示文稿";
        return new QuotaExceededException(REASON_FEATURE,
                feature + "需升级 Pro 后使用，免费版可继续用刷题、闪卡与导师答疑",
                kind, 0, limit, null);
    }

    /** 公平使用上限（异常用量保护） */
    public static QuotaExceededException costCap(QuotaKind kind, int limit) {
        return new QuotaExceededException(REASON_COST_CAP,
                "今日 AI 用量已达公平使用上限，明日恢复", kind, limit, limit, null);
    }

    /**
     * 活跃文档数达套餐上限。
     *
     * <p>这不是"额度"而是"容量"：给用户的出路不是明天再来，而是<b>归档/删除</b>旧讲义或升级。
     * 前端据 {@code reason=DOC_LIMIT} 渲染对应的两个动作，不要复用额度用完的文案。
     */
    public static QuotaExceededException docLimit(int used, int limit) {
        QuotaExceededException ex = new QuotaExceededException(REASON_DOC_LIMIT,
                "讲义数量已达当前套餐上限（" + used + "/" + limit + " 本），归档或删除旧讲义后可继续添加",
                null, used, limit, null);
        ex.detail.put("docCount", used);
        ex.detail.put("maxDocs", limit);
        return ex;
    }
}
