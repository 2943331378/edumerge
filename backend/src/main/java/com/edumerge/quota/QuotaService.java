package com.edumerge.quota;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    /** 按动作累计「预扣的 credits」，供管理端做权重-vs-真实成本对账 */
    private static final String CHARGED_KEY = "quota:charged:";
    private static final Duration CHARGED_TTL = Duration.ofDays(31);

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

    /**
     * 退还脚本：最多退回到 0，绝不出现负的 used（负值会让"今日已用"显示成 0 并掩盖真实用量）。
     * 返回实际退还数量。
     */
    private static final DefaultRedisScript<Long> REFUND_SCRIPT = new DefaultRedisScript<>(
            "local used = tonumber(redis.call('GET', KEYS[1]) or '0') "
                    + "local cost = tonumber(ARGV[1]) "
                    + "local take = math.min(used, cost) "
                    + "if take > 0 then redis.call('DECRBY', KEYS[1], take) end "
                    + "return take",
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final QuotaProperties props;
    private final EntitlementService entitlementService;

    /** fail-open 放行次数：可用性兜底不能静默，管理端要能看到"今天有多少次没算账" */
    private final java.util.concurrent.atomic.AtomicLong failOpenCount =
            new java.util.concurrent.atomic.AtomicLong();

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

        LocalDate today = LocalDate.now();
        boolean softCapped = softCapped(userId, today);
        int limit = effectiveLimit(userId, plan, today, softCapped);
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
                // 软顶已经在 effectiveLimit 里把今日额度打折；这里仍留一条 WARN 便于
                // 追踪"用户连续两日高消耗"的模式（次日仍有该用户日志 = 要升级硬顶还是套餐）
                if (props.getSoftCapYuan() > 0 && spentMicros >= (long) (props.getSoftCapYuan() * 1_000_000L)) {
                    log.warn("[配额] 用户当日成本已超软顶: userId={}, spentYuan={}", userId, spentMicros / 1_000_000.0);
                }
                log.info("[配额] 额度不足: userId={}, kind={}, used={}, limit={}, cost={}, softCapped={}",
                        userId, kind, used, limit, cost, softCapped);
                throw QuotaExceededException.exhausted(kind, used, limit,
                        today.plusDays(1).atStartOfDay(), softCapped);
            }
            int used = ret.intValue();
            recordCharge(userId, kind, cost, today);
            return new QuotaResult(true, kind, cost, used, limit, Math.max(0, limit - used),
                    today.plusDays(1).atStartOfDay());
        } catch (QuotaExceededException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[配额] Redis 扣减失败: userId={}, kind={}, error={}", userId, kind, e.getMessage());
            return degrade(kind, limit, userId);
        }
    }

    /**
     * 退还<b>本次请求</b>已预扣的额度（一次请求最多退一次）。
     *
     * <p>面向两类场景：
     * <ul>
     *   <li>服务抛出 {@code PreconditionFailedException}（前置条件不满足，模型一次没调用）；</li>
     *   <li>服务返回空结果（如知识图谱/流程笔记在"没有资料"时返回空集合）——
     *       这类响应看似成功，但同样没有 token 消耗，不该收费。</li>
     * </ul>
     */
    public void refundCurrentRequest() {
        QuotaKind kind = QuotaChargeContext.takeChargedKind();
        if (kind == null) {
            return;
        }
        Long userId;
        try {
            userId = com.edumerge.security.SecurityUtils.getCurrentUserId();
        } catch (RuntimeException e) {
            return;
        }
        refund(userId, kind, weightOf(kind), LocalDate.now());
    }

    /**
     * 退还一次预扣（仅用于「已扣费但请求未真正执行」的补偿）。
     *
     * <p>典型场景：AI 资料生成已按 DOC_GEN 扣了 15 credits，但落库时撞到文档容量墙
     * ——用户什么都没得到却少了额度。此时必须退还，否则容量墙变成了"扣费陷阱"。
     *
     * <p>与「超限后回滚」的区别：这里退的是<b>业务失败</b>的扣费，不是为了让超限请求通过
     * 而反向冲销。退还有上限（不超过已用量），并发下也不会把 used 减成负数。
     */
    public void refund(Long userId, QuotaKind kind, int credits, LocalDate date) {
        if (userId == null || kind == null || credits <= 0) {
            return;
        }
        try {
            Long refunded = redisTemplate.execute(REFUND_SCRIPT,
                    List.of(CREDITS_KEY + userId + ":" + date),
                    String.valueOf(credits));
            if (refunded != null && refunded > 0) {
                redisTemplate.opsForHash().increment(CHARGED_KEY + date, kind.name(), -refunded);
                // refund 可能是该 key 的第一次写入（如当日尚无成功扣费），
                // 不设 TTL 会留下一个永不过期的负值 hash——31 天后自然消失即可
                redisTemplate.expire(CHARGED_KEY + date, CHARGED_TTL);
                log.info("[配额] 已退还业务失败预扣: userId={}, kind={}, credits={}", userId, kind, refunded);
            }
        } catch (Exception e) {
            log.warn("[配额] 退还预扣失败: userId={}, kind={}, error={}", userId, kind, e.getMessage());
        }
    }

    /** 只读查询今日额度（不扣减、不抛异常） */
    public QuotaResult peek(Long userId) {
        PlanSnapshot plan = entitlementService.get(userId);
        if (!props.isEnabled() || plan.unlimited()) {
            return QuotaResult.unlimited(null);
        }
        LocalDate today = LocalDate.now();
        int limit = effectiveLimit(userId, plan, today, softCapped(userId, today));
        int used = readUsed(userId, today);
        return new QuotaResult(true, null, 0, used, limit, Math.max(0, limit - used),
                today.plusDays(1).atStartOfDay());
    }

    /**
     * 今日额度是否因「昨日成本超过软顶」被减半。
     *
     * <p>实现刻意<b>无状态</b>：不写"明天降额"的标记，而是每次读取昨日成本现算。
     * 这样进程重启、Redis 被清、部署换实例都不会丢失/误留惩罚；
     * 代价是每次多一次 Redis GET（毫秒级，且与已有额度读取同源）。
     */
    public boolean softCapped(Long userId) {
        return softCapped(userId, LocalDate.now());
    }

    private boolean softCapped(Long userId, LocalDate today) {
        if (!props.isEnabled() || props.getSoftCapYuan() <= 0) {
            return false;
        }
        long yesterdayMicros = readCostMicros(userId, today.minusDays(1));
        return yesterdayMicros >= (long) (props.getSoftCapYuan() * 1_000_000L);
    }

    /** 全站某日按动作的预扣 credits（管理端权重校准用） */
    public Map<String, Long> chargedCreditsByAction(LocalDate date) {
        Map<String, Long> result = new HashMap<>();
        try {
            Map<Object, Object> raw = redisTemplate.opsForHash().entries(CHARGED_KEY + date);
            raw.forEach((k, v) -> {
                try {
                    result.put(String.valueOf(k), Long.parseLong(String.valueOf(v)));
                } catch (NumberFormatException ignored) {
                    // 脏值忽略：看板不能因为一条异常数据整页失败
                }
            });
        } catch (Exception e) {
            log.debug("[配额] 读取按动作扣减统计失败: {}", e.getMessage());
        }
        return result;
    }

    /** fail-open 触发次数（可用性兜底是否在悄悄放行，管理端必须可见） */
    public long failOpenCount() {
        return failOpenCount.get();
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

    /** 读取管理员为该用户设定的额度覆盖；无覆盖/非法值返回 null */
    private Integer readOverride(Long userId) {
        try {
            String override = redisTemplate.opsForValue().get(LIMIT_OVERRIDE_KEY + userId);
            if (override != null && !override.isBlank()) {
                int v = Integer.parseInt(override);
                return v > 0 ? v : null;
            }
        } catch (Exception ignored) {
            // Redis 异常时回落套餐额度
        }
        return null;
    }

    /**
     * 实际生效额度 = 基础额度（套餐/覆盖值）× 软顶系数。
     *
     * <p>软顶打折<b>不作用于管理员手动覆盖的额度</b>：覆盖值本身就是人工干预，
     * 再乘折扣会让运营"调了没生效"（例如运营为投诉用户临时调高额度）。
     */
    private int effectiveLimit(Long userId, PlanSnapshot plan, LocalDate today, boolean softCapped) {
        Integer override = readOverride(userId);
        int base = override != null ? override : Math.max(1, plan.dailyCredits());
        if (!softCapped || override != null) {
            return base;
        }
        double ratio = props.getSoftCapRatio() > 0 && props.getSoftCapRatio() <= 1
                ? props.getSoftCapRatio() : 0.5;
        int reduced = (int) Math.floor(base * ratio);
        log.info("[配额] 软顶生效，今日额度打折: userId={}, base={}, ratio={}, limit={}",
                userId, base, ratio, Math.max(1, reduced));
        return Math.max(1, reduced);
    }

    /**
     * 记录一次「实际扣了哪些动作多少 credits」。
     *
     * <p>为什么不用 {@code usage_events.credits}：那张表是<b>模型调用级</b>流水，
     * 而扣费是<b>请求级</b>——讲解一次扣 40，内部却有 11 次模型调用，
     * 逐条写 40 会把"名义消耗"放大成 440，对账反而失真。
     * 因此在扣费点单独按天累计，管理端用它与真实 token 成本做偏差分析。
     */
    private void recordCharge(Long userId, QuotaKind kind, int cost, LocalDate today) {
        try {
            String key = CHARGED_KEY + today;
            Long total = redisTemplate.opsForHash().increment(key, kind.name(), cost);
            // 只在首次写入时设 TTL，避免每次扣费都多一次 EXPIRE 往返
            if (total != null && total == cost) {
                redisTemplate.expire(key, CHARGED_TTL);
            }
        } catch (Exception e) {
            // 统计失败绝不影响已成功的扣费
            log.debug("[配额] 按动作扣减统计写入失败: {}", e.getMessage());
        }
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
            long count = failOpenCount.incrementAndGet();
            log.warn("[配额] Redis 不可用，按 fail-open 放行: userId={}, kind={}, 累计放行={}",
                    userId, kind, count);
            return new QuotaResult(true, kind, 0, 0, limit, limit,
                    LocalDate.now().plusDays(1).atStartOfDay());
        }
        log.error("[配额] Redis 不可用且 fail-open=false，拒绝请求: userId={}, kind={}", userId, kind);
        // 503 而非 402：这是基础设施故障，不是"该付费了"
        throw new QuotaUnavailableException(kind);
    }

    private long millisUntilMidnight() {
        long ms = Duration.between(LocalDateTime.now(), LocalDate.now().plusDays(1).atStartOfDay()).toMillis();
        return Math.max(ms, 60_000L);
    }
}
