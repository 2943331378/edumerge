package com.edumerge.quota;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 配额服务：按 credits 权重原子扣减。
 *
 * <p><b>与 v1 的关键差异</b>
 * <ol>
 *   <li>单位从「调用次数」改为「成本权重」——同样 30 额度，点对话和点讲解的实际成本可比。</li>
 *   <li>扣减用 Lua 一次性完成「检查 + 扣减」，<b>不满足则不动计数</b>。
 *       v1 的 {@code LectureService.tryConsumeGenerationQuota} 是 INCR 后判断、超限不回滚，
 *       导致 used 虚高（第 6 次被拒时计数已经是 6）。</li>
 *   <li>一个 HTTP 请求只扣一次。v1 里 lecture 会同时扣 {@code ai:daily} 与 {@code lecture:quota}。</li>
 *   <li>拒绝走 40201 而不是 429。</li>
 * </ol>
 *
 * <p><b>降级策略</b>：Redis 不可用时按 {@code app.quota.fail-open} 决定放行还是拒绝。
 * 当前默认放行——支付上线前，可用性优先于超支；上线后应改为 false 并依赖成本硬顶兜底。
 */
@Slf4j
@Service
public class QuotaService {

    private static final String CREDITS_KEY = "quota:credits:";
    private static final String LIMIT_OVERRIDE_KEY = "quota:limit:user:";
    private static final String COST_KEY = "quota:cost:";

    /**
     * 原子扣减脚本。
     *
     * <p>返回：&gt;0 = 扣减成功后的今日已用；&lt;0 = 拒绝，绝对值编码为 {@code used + 1}
     * （用 {@code -(used+1)} 是为了让 used=0 与"成功返回 0"区分开）。
     */
    private static final DefaultRedisScript<Long> CONSUME_SCRIPT = new DefaultRedisScript<>(
            "local used = tonumber(redis.call('GET', KEYS[1]) or '0') "
                    + "local limit = tonumber(ARGV[1]) "
                    + "local cost = tonumber(ARGV[2]) "
                    + "local ttl = tonumber(ARGV[3]) "
                    + "if used + cost > limit then return -(used + 1) end "
                    + "local newUsed = redis.call('INCRBY', KEYS[1], cost) "
                    + "if newUsed == cost then redis.call('PEXPIRE', KEYS[1], ttl) end "
                    + "return newUsed",
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final QuotaProperties props;
    private final EntitlementService entitlementService;

    public QuotaService(StringRedisTemplate redisTemplate,
                        QuotaProperties props,
                        EntitlementService entitlementService) {
        this.redisTemplate = redisTemplate;
        this.props = props;
        this.entitlementService = entitlementService;
    }

    /**
     * 尝试消耗一次配额。
     *
     * @return 成功时的额度快照
     * @throws QuotaExceededException 额度耗尽 / 能力未解锁 / 触发成本硬顶
     */
    public QuotaResult consume(Long userId, QuotaKind kind) {
        PlanSnapshot plan = entitlementService.get(userId);

        // ADMIN 与总开关关闭：不扣配额（但仍由 UsageMeter 记成本）
        if (!props.isEnabled() || plan.unlimited()) {
            return QuotaResult.unlimited(kind);
        }

        // 能力墙：Free 层锁掉重成本能力（讲解文稿 / 演示文稿）
        if (!plan.allows(kind)) {
            log.info("[配额] 能力未解锁: userId={}, kind={}, plan={}", userId, kind, plan.planCode());
            throw QuotaExceededException.featureLocked(kind, plan.dailyCredits());
        }

        int limit = resolveLimit(userId, plan);
        LocalDate today = LocalDate.now();
        long ttlMs = millisUntilMidnight();
        int cost = props.weightOf(kind);

        // 成本硬顶：异常用量保护（按真实 token 成本，不按次数）
        long spentMicros = readCostMicros(userId, today);
        long hardCapMicros = (long) (props.getHardCapYuan() * 1_000_000L);
        if (hardCapMicros > 0 && spentMicros >= hardCapMicros) {
            log.warn("[配额] 触发成本硬顶: userId={}, spentYuan={}", userId, spentMicros / 1_000_000.0);
            throw QuotaExceededException.costCap(kind, limit);
        }

        try {
            Long ret = redisTemplate.execute(CONSUME_SCRIPT,
                    List.of(CREDITS_KEY + userId + ":" + today),
                    String.valueOf(limit), String.valueOf(cost), String.valueOf(ttlMs));
            if (ret == null) {
                return degrade(kind, limit, userId);
            }
            if (ret < 0) {
                int used = (int) (-ret - 1);
                // 软顶只告警不阻断（次日降额属于运营策略，Phase B 再做）
                if (props.getSoftCapYuan() > 0 && spentMicros >= (long) (props.getSoftCapYuan() * 1_000_000L)) {
                    log.warn("[配额] 用户触及成本软顶: userId={}, spentYuan={}", userId, spentMicros / 1_000_000.0);
                }
                log.info("[配额] 额度不足: userId={}, kind={}, used={}, limit={}, cost={}",
                        userId, kind, used, limit, cost);
                throw QuotaExceededException.exhausted(kind, used, limit,
                        today.plusDays(1).atStartOfDay());
            }
            int used = ret.intValue();
            return new QuotaResult(true, kind, cost, used, limit, Math.max(0, limit - used),
                    today.plusDays(1).atStartOfDay());
        } catch (QuotaExceededException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[配额] Redis 扣减失败: userId={}, kind={}, error={}", userId, kind, e.getMessage());
            return degrade(kind, limit, userId);
        }
    }

    /** 只读查询今日额度（不扣减、不抛异常） */
    public QuotaResult peek(Long userId) {
        PlanSnapshot plan = entitlementService.get(userId);
        if (!props.isEnabled() || plan.unlimited()) {
            return QuotaResult.unlimited(null);
        }
        int limit = resolveLimit(userId, plan);
        LocalDate today = LocalDate.now();
        int used = readUsed(userId, today);
        return new QuotaResult(true, null, 0, used, limit, Math.max(0, limit - used),
                today.plusDays(1).atStartOfDay());
    }

    /** 该动作的权重（前端展示"本次消耗 N 额度"用） */
    public int weightOf(QuotaKind kind) {
        return props.weightOf(kind);
    }

    /** 管理端为用户单独设定每日额度（0 或负数 = 清除覆盖，回落套餐值） */
    public void overrideLimit(Long userId, Integer limit) {
        try {
            String key = LIMIT_OVERRIDE_KEY + userId;
            if (limit == null || limit <= 0) {
                redisTemplate.delete(key);
                return;
            }
            redisTemplate.opsForValue().set(key, String.valueOf(limit), 30, TimeUnit.DAYS);
        } catch (Exception e) {
            log.warn("[配额] 额度覆盖写入失败: userId={}, error={}", userId, e.getMessage());
        }
    }

    /** 读取今日已消耗成本（微元），成本看板与硬顶判断共用 */
    public long readCostMicros(Long userId, LocalDate date) {
        try {
            String value = redisTemplate.opsForValue().get(COST_KEY + userId + ":" + date);
            return value == null ? 0L : Long.parseLong(value);
        } catch (Exception e) {
            return 0L;
        }
    }

    // ===== 内部 =====

    private int resolveLimit(Long userId, PlanSnapshot plan) {
        try {
            String override = redisTemplate.opsForValue().get(LIMIT_OVERRIDE_KEY + userId);
            if (override != null && !override.isBlank()) {
                int v = Integer.parseInt(override);
                if (v > 0) return v;
            }
        } catch (Exception ignored) {
            // Redis 异常时回落套餐额度
        }
        return Math.max(1, plan.dailyCredits());
    }

    private int readUsed(Long userId, LocalDate date) {
        try {
            String value = redisTemplate.opsForValue().get(CREDITS_KEY + userId + ":" + date);
            return value == null ? 0 : Integer.parseInt(value);
        } catch (Exception e) {
            return 0;
        }
    }

    private QuotaResult degrade(QuotaKind kind, int limit, Long userId) {
        if (props.isFailOpen()) {
            log.warn("[配额] Redis 不可用，按 fail-open 放行: userId={}, kind={}", userId, kind);
            return new QuotaResult(true, kind, 0, 0, limit, limit,
                    LocalDate.now().plusDays(1).atStartOfDay());
        }
        log.error("[配额] Redis 不可用且 fail-open=false，拒绝请求: userId={}, kind={}", userId, kind);
        throw QuotaExceededException.exhausted(kind, limit, limit, LocalDate.now().plusDays(1).atStartOfDay());
    }

    private long millisUntilMidnight() {
        long ms = Duration.between(LocalDateTime.now(), LocalDate.now().plusDays(1).atStartOfDay()).toMillis();
        return Math.max(ms, 60_000L);
    }
}
