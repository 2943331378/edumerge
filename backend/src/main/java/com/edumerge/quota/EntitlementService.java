package com.edumerge.quota;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.Plan;
import com.edumerge.entity.User;
import com.edumerge.entity.UserEntitlement;
import com.edumerge.mapper.PlanMapper;
import com.edumerge.mapper.UserEntitlementMapper;
import com.edumerge.mapper.UserMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 权益服务：回答「这个用户现在属于哪个档位、有哪些能力、每天多少额度」。
 *
 * <p><b>数据来源铁律</b>：权益的唯一事实来源是 MySQL {@code user_entitlements} + {@code users.role}。
 * Redis 只做 60 秒缓存——v1 把额度直接写在 Redis，清库/换实例即丢，且无法表达到期时间。
 *
 * <p>Phase A 阶段该表可能为空，此时所有非 ADMIN 用户按 FREE 处理，行为与升级前一致。
 */
@Slf4j
@Service
public class EntitlementService {

    private static final String CACHE_KEY = "ent:user:";
    private static final Duration CACHE_TTL = Duration.ofSeconds(60);
    private static final long PLAN_CACHE_MS = 5 * 60 * 1000L;

    private final UserEntitlementMapper entitlementMapper;
    private final PlanMapper planMapper;
    private final UserMapper userMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final QuotaProperties props;

    /** 套餐定义本地缓存（plans 只有几行，5 分钟刷新一次足够） */
    private final Map<String, Plan> planCache = new ConcurrentHashMap<>();
    private volatile long planCacheLoadedAt = 0L;

    public EntitlementService(UserEntitlementMapper entitlementMapper,
                             PlanMapper planMapper,
                             UserMapper userMapper,
                             StringRedisTemplate redisTemplate,
                             ObjectMapper objectMapper,
                             QuotaProperties props) {
        this.entitlementMapper = entitlementMapper;
        this.planMapper = planMapper;
        this.userMapper = userMapper;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /** 取用户权益快照（带 60s Redis 缓存） */
    public PlanSnapshot get(Long userId) {
        if (userId == null) {
            return PlanSnapshot.free(props.getFreeDailyCredits(), 8);
        }

        String cached = readCache(userId);
        if (cached != null) {
            PlanSnapshot snapshot = parseCache(cached);
            if (snapshot != null) {
                return snapshot;
            }
        }

        PlanSnapshot snapshot = loadFromDb(userId);
        writeCache(userId, snapshot);
        return snapshot;
    }

    /** 权益变更后清缓存（兑换码到账、管理员调档时调用） */
    public void invalidate(Long userId) {
        try {
            redisTemplate.delete(CACHE_KEY + userId);
        } catch (Exception e) {
            log.warn("[权益] 缓存清除失败: userId={}, error={}", userId, e.getMessage());
        }
    }

    /**
     * 发放/续期权益。
     *
     * <p><b>叠加规则</b>：若用户当前权益仍在有效期内，从原到期日往后顺延（不吞掉剩余天数）；
     * 否则从当前时间起算。这条规则决定了「续费不亏」的用户体验——如果每次都从今天重算，
     * 用户提前续费就等于白扔剩余天数，会被投诉。
     *
     * @return 发放后的到期时间
     */
    @org.springframework.transaction.annotation.Transactional
    public LocalDateTime grant(Long userId, String planCode, int days, String source) {
        if (days <= 0) {
            throw new IllegalArgumentException("赠送天数必须大于 0");
        }
        // 原子续期：并发兑换两个码也不会丢掉一次（见 Mapper 上的说明）
        int affected = entitlementMapper.extendExisting(userId, planCode, days, source);
        if (affected == 0) {
            UserEntitlement created = UserEntitlement.builder()
                    .userId(userId)
                    .planCode(planCode)
                    .expireAt(LocalDateTime.now().plusDays(days))
                    .source(source)
                    .build();
            try {
                entitlementMapper.insert(created);
            } catch (org.springframework.dao.DuplicateKeyException e) {
                // 并发首次发放：另一个事务已插入，改为续期即可
                entitlementMapper.extendExisting(userId, planCode, days, source);
            }
        }
        invalidate(userId);

        UserEntitlement after = entitlementMapper.selectById(userId);
        LocalDateTime until = after != null ? after.getExpireAt() : LocalDateTime.now().plusDays(days);
        log.info("[权益] 发放成功: userId={}, plan={}, days={}, until={}, source={}",
                userId, planCode, days, until, source);
        return until;
    }

    /**
     * 当前有效付费权益（不含 FREE / 已过期 / ADMIN）。
     *
     * <p>注意：这里不做 ADMIN 排除查询（role 不在本表），调用方统计"付费用户"时应以
     * {@code source} 是否为空作为辅助判断——ADMIN 一般不会写权益行。
     */
    public List<UserEntitlement> listActivePaid() {
        return entitlementMapper.selectList(new LambdaQueryWrapper<UserEntitlement>()
                .ne(UserEntitlement::getPlanCode, "FREE")
                .isNotNull(UserEntitlement::getExpireAt)
                .gt(UserEntitlement::getExpireAt, LocalDateTime.now()));
    }

    /** 有效付费用户数 */
    public long countActivePaid() {
        Long count = entitlementMapper.selectCount(new LambdaQueryWrapper<UserEntitlement>()
                .ne(UserEntitlement::getPlanCode, "FREE")
                .isNotNull(UserEntitlement::getExpireAt)
                .gt(UserEntitlement::getExpireAt, LocalDateTime.now()));
        return count == null ? 0 : count;
    }

    /** 未来 N 天内到期的付费权益数（运营预警） */
    public long countExpiringWithin(int days) {
        LocalDateTime now = LocalDateTime.now();
        Long count = entitlementMapper.selectCount(new LambdaQueryWrapper<UserEntitlement>()
                .ne(UserEntitlement::getPlanCode, "FREE")
                .isNotNull(UserEntitlement::getExpireAt)
                .gt(UserEntitlement::getExpireAt, now)
                .le(UserEntitlement::getExpireAt, now.plusDays(Math.max(1, days))));
        return count == null ? 0 : count;
    }

    /** 指定区间内到期的付费权益（到期提醒任务用） */
    public List<UserEntitlement> listExpiringBetween(LocalDateTime from, LocalDateTime to) {
        return entitlementMapper.selectList(new LambdaQueryWrapper<UserEntitlement>()
                .ne(UserEntitlement::getPlanCode, "FREE")
                .isNotNull(UserEntitlement::getExpireAt)
                .ge(UserEntitlement::getExpireAt, from)
                .le(UserEntitlement::getExpireAt, to));
    }

    /**
     * 月度经常性收入（分）。
     *
     * <p>按套餐原价折算到 30 天口径：季卡 ¥69 → ¥23/月。这是"如果用户持续续费"的
     * 稳态收入估算，不是当月实收——当月实收需要订单表，等接真实支付再补。
     */
    public long monthlyRevenueCent() {
        long total = 0;
        for (UserEntitlement e : listActivePaid()) {
            Plan plan = planOf(e.getPlanCode());
            if (plan == null || plan.getPriceCent() == null || plan.getDurationDays() == null
                    || plan.getDurationDays() <= 0) {
                continue;
            }
            total += Math.round(plan.getPriceCent() * 30.0 / plan.getDurationDays());
        }
        return total;
    }

    /**
     * 扫描并降级已过期权益（定时任务调用）。
     *
     * <p>注意：{@link #get(Long)} 在读取时已经会把过期权益当 FREE 处理，所以这里是
     * <b>数据规整</b>而非兜底——不跑任务功能也不会错，只是管理端的档位统计会显示过期用户。
     *
     * @return 降级人数
     */
    @org.springframework.transaction.annotation.Transactional
    public int downgradeExpired() {
        LocalDateTime now = LocalDateTime.now();
        var expired = entitlementMapper.selectList(new LambdaQueryWrapper<UserEntitlement>()
                .ne(UserEntitlement::getPlanCode, "FREE")
                .isNotNull(UserEntitlement::getExpireAt)
                .lt(UserEntitlement::getExpireAt, now));
        if (expired.isEmpty()) {
            return 0;
        }
        for (UserEntitlement e : expired) {
            // 必须用 UpdateWrapper 显式 set null：MyBatis-Plus 默认忽略 null 字段，
            // 若用 updateById 传 expireAt=null，生成的 SQL 里根本不会有 SET expire_at = NULL。
            entitlementMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserEntitlement>()
                    .eq(UserEntitlement::getUserId, e.getUserId())
                    .set(UserEntitlement::getPlanCode, "FREE")
                    .set(UserEntitlement::getExpireAt, null)
                    .set(UserEntitlement::getSource, "EXPIRED"));
            invalidate(e.getUserId());
            log.info("[权益] 已过期降级: userId={}, 原套餐={}, 到期={}",
                    e.getUserId(), e.getPlanCode(), e.getExpireAt());
        }
        return expired.size();
    }


    private PlanSnapshot loadFromDb(Long userId) {
        // 1. ADMIN 豁免（红线：管理员不受 C 端配额影响）
        User user = userMapper.selectById(userId);
        if (user != null && "ADMIN".equalsIgnoreCase(user.getRole())) {
            return PlanSnapshot.admin();
        }

        // 2. 查权益记录
        UserEntitlement entitlement = entitlementMapper.selectById(userId);
        LocalDateTime now = LocalDateTime.now();
        if (entitlement == null || !entitlement.isActive(now)) {
            if (entitlement != null) {
                log.info("[权益] 用户权益已过期，降级 FREE: userId={}, plan={}, expireAt={}",
                        userId, entitlement.getPlanCode(), entitlement.getExpireAt());
            }
            return defaultFree();
        }

        // 3. 按套餐定义组装能力与额度
        Plan plan = planOf(entitlement.getPlanCode());
        if (plan == null) {
            log.warn("[权益] 套餐定义不存在，按 FREE 处理: userId={}, plan={}",
                    userId, entitlement.getPlanCode());
            return defaultFree();
        }
        return new PlanSnapshot(
                plan.getCode(),
                entitlement.getExpireAt(),
                plan.getDailyCredits() != null && plan.getDailyCredits() > 0
                        ? plan.getDailyCredits() : props.getFreeDailyCredits(),
                plan.getMaxDocs() != null ? plan.getMaxDocs() : 8,
                parseFeatures(plan.getEntitlementsJson()),
                false);
    }

    private PlanSnapshot defaultFree() {
        // 套餐表尚未初始化时也要能用：额度取配置，能力按 Free 关闭重成本能力
        Plan plan = planOf("FREE");
        if (plan != null) {
            return new PlanSnapshot("FREE", null,
                    plan.getDailyCredits() != null && plan.getDailyCredits() > 0
                            ? plan.getDailyCredits() : props.getFreeDailyCredits(),
                    plan.getMaxDocs() != null ? plan.getMaxDocs() : 8,
                    parseFeatures(plan.getEntitlementsJson()),
                    false);
        }
        return PlanSnapshot.free(props.getFreeDailyCredits(), 8);
    }

    private Plan planOf(String code) {
        refreshPlanCacheIfNeeded();
        return planCache.get(code);
    }

    private void refreshPlanCacheIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - planCacheLoadedAt < PLAN_CACHE_MS && !planCache.isEmpty()) {
            return;
        }
        synchronized (this) {
            if (now - planCacheLoadedAt < PLAN_CACHE_MS && !planCache.isEmpty()) {
                return;
            }
            try {
                var plans = planMapper.selectList(
                        new LambdaQueryWrapper<Plan>().eq(Plan::getStatus, "ACTIVE"));
                Map<String, Plan> loaded = new HashMap<>();
                for (Plan p : plans) {
                    loaded.put(p.getCode(), p);
                }
                planCache.clear();
                planCache.putAll(loaded);
                planCacheLoadedAt = now;
            } catch (Exception e) {
                // 查库失败保留旧缓存（首次失败则空缓存，调用方回落 FREE）
                log.warn("[权益] 套餐表加载失败，沿用旧缓存: {}", e.getMessage());
                planCacheLoadedAt = now;
            }
        }
    }

    private Set<String> parseFeatures(String json) {
        if (json == null || json.isBlank()) {
            return Set.of();
        }
        try {
            Map<String, Object> raw = objectMapper.readValue(json, new TypeReference<>() {});
            Set<String> enabled = new java.util.HashSet<>();
            raw.forEach((k, v) -> {
                if (Boolean.TRUE.equals(v)) enabled.add(k);
            });
            return Set.copyOf(enabled);
        } catch (Exception e) {
            log.warn("[权益] 能力开关解析失败: {}", e.getMessage());
            return Set.of();
        }
    }

    private String readCache(Long userId) {
        try {
            return redisTemplate.opsForValue().get(CACHE_KEY + userId);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeCache(Long userId, PlanSnapshot snapshot) {
        try {
            long expireEpoch = snapshot.expireAt() == null ? 0L
                    : snapshot.expireAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            String value = String.join("|",
                    snapshot.planCode(),
                    String.valueOf(expireEpoch),
                    String.valueOf(snapshot.dailyCredits()),
                    String.valueOf(snapshot.maxDocs()),
                    String.join(",", snapshot.features()),
                    snapshot.unlimited() ? "1" : "0");
            redisTemplate.opsForValue().set(CACHE_KEY + userId, value, CACHE_TTL);
        } catch (Exception e) {
            log.debug("[权益] 缓存写入失败（不影响功能）: {}", e.getMessage());
        }
    }

    private PlanSnapshot parseCache(String value) {
        try {
            String[] parts = value.split("\\|", -1);
            if (parts.length < 6) return null;
            long expireEpoch = Long.parseLong(parts[1]);
            LocalDateTime expireAt = expireEpoch == 0L ? null
                    : LocalDateTime.ofInstant(Instant.ofEpochMilli(expireEpoch), ZoneId.systemDefault());
            Set<String> features = parts[4].isBlank() ? Set.of()
                    : Set.of(parts[4].split(","));
            return new PlanSnapshot(parts[0], expireAt,
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]),
                    features, "1".equals(parts[5]));
        } catch (Exception e) {
            return null;
        }
    }
}
