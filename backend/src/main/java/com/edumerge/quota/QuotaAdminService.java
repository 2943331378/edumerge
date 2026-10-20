package com.edumerge.quota;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.User;
import com.edumerge.mapper.UsageEventMapper;
import com.edumerge.mapper.UserMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端配额与成本看板服务。
 *
 * <p>这是 G1 闸门的执行工具：能回答「这个用户本月让我们花了多少钱」，
 * 才能判断定价是否成立、哪些功能在烧钱。
 */
@Slf4j
@Service
public class QuotaAdminService {

    /** 管理端单次最多返回的用户数（防全表遍历拖死管理页） */
    private static final int MAX_USER_ROWS = 500;

    private final UserMapper userMapper;
    private final QuotaService quotaService;
    private final EntitlementService entitlementService;
    private final UsageEventMapper usageEventMapper;
    private final UsageMeter usageMeter;
    private final QuotaProperties props;

    public QuotaAdminService(UserMapper userMapper,
                             QuotaService quotaService,
                             EntitlementService entitlementService,
                             UsageEventMapper usageEventMapper,
                             UsageMeter usageMeter,
                             QuotaProperties props) {
        this.userMapper = userMapper;
        this.quotaService = quotaService;
        this.entitlementService = entitlementService;
        this.usageEventMapper = usageEventMapper;
        this.usageMeter = usageMeter;
        this.props = props;
    }

    /** 用户列表 + 今日额度消耗（credits 口径，不再是「讲解次数」） */
    public List<Map<String, Object>> listUserQuotas() {
        List<User> users = userMapper.selectList(new LambdaQueryWrapper<User>()
                .orderByAsc(User::getUsername)
                .last("LIMIT " + MAX_USER_ROWS));
        List<Map<String, Object>> result = new ArrayList<>(users.size());
        for (User user : users) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", user.getId());
            item.put("username", user.getUsername());
            item.put("displayName", user.getDisplayName());

            PlanSnapshot plan = entitlementService.get(user.getId());
            QuotaResult quota = quotaService.peek(user.getId());
            item.put("planCode", plan.planCode());
            item.put("expireAt", plan.expireAt() == null ? null : plan.expireAt().toString());
            item.put("limit", quota.limit());
            item.put("used", quota.used());
            item.put("remaining", quota.remaining());
            item.put("unlimited", plan.unlimited());
            item.put("resetAt", quota.resetAt() == null ? null : quota.resetAt().toString());
            // 今日真实成本（来自 token 流水，口径与额度不同，仅供排障）
            long costMicros = quotaService.readCostMicros(user.getId(), LocalDate.now());
            item.put("todayCostYuan", yuan(costMicros));
            result.add(item);
        }
        return result;
    }

    /** 管理员单独设定每日额度（credits）；limit ≤ 0 表示清除覆盖、回落套餐值 */
    public void updateLimit(Long userId, Integer limit) {
        quotaService.overrideLimit(userId, limit);
        log.info("[配额] 管理员调整额度: userId={}, limit={}", userId, limit);
    }

    /**
     * 成本汇总（按品类 / 按用户 / 按日）。
     *
     * @param days 回溯天数（含今天）
     */
    public Map<String, Object> costSummary(int days) {
        int span = Math.max(1, Math.min(days, 90));
        LocalDateTime from = LocalDate.now().minusDays(span - 1L).atStartOfDay();

        Map<String, Object> total = usageEventMapper.sumTotalSince(from);
        long totalMicros = toLong(total == null ? null : total.get("costMicros"));
        long totalCalls = toLong(total == null ? null : total.get("calls"));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("days", span);
        data.put("from", from.toString());
        data.put("totalCostYuan", yuan(totalMicros));
        data.put("totalCalls", totalCalls);

        List<Map<String, Object>> byAction = new ArrayList<>();
        for (Map<String, Object> row : usageEventMapper.sumByAction(from)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("action", row.get("action"));
            item.put("calls", toLong(row.get("calls")));
            item.put("costYuan", yuan(toLong(row.get("costMicros"))));
            item.put("credits", toLong(row.get("credits")));
            item.put("promptTokens", toLong(row.get("promptTokens")));
            item.put("completionTokens", toLong(row.get("completionTokens")));
            byAction.add(item);
        }
        data.put("byAction", byAction);

        List<Map<String, Object>> byUser = new ArrayList<>();
        for (Map<String, Object> row : usageEventMapper.sumByUser(from, 20)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", toLong(row.get("userId")));
            item.put("username", row.get("username"));
            item.put("calls", toLong(row.get("calls")));
            item.put("costYuan", yuan(toLong(row.get("costMicros"))));
            byUser.add(item);
        }
        data.put("topUsers", byUser);

        List<Map<String, Object>> byDay = new ArrayList<>();
        for (Map<String, Object> row : usageEventMapper.sumByDay(from)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("day", String.valueOf(row.get("day")));
            item.put("calls", toLong(row.get("calls")));
            item.put("costYuan", yuan(toLong(row.get("costMicros"))));
            byDay.add(item);
        }
        data.put("byDay", byDay);

        // 埋点自身健康度：落库失败/队列丢弃会让成本数据失真，必须可见
        data.put("meter", usageMeter.stats());
        // fail-open 次数：Redis 故障期间"没算账"的请求量，事后追账时要知道漏了多少
        data.put("failOpenCount", quotaService.failOpenCount());
        return data;
    }

    /**
     * 权重校准：把「预扣的 credits」与「真实 token 成本」按动作摆在一起。
     *
     * <p>这是定价的地基。权重是拍出来的相对单位，模型一降价/一涨价就会失真；
     * 只有看到「某动作平均每次调用成本 ¥X，而收取的 credits 折合 ¥Y」，才能判断
     * 该调权重还是调价格。生产实测曾出现 CARD_GEN 权重虚高约 5 倍的情况，
     * 这类偏差不会自己暴露，必须有一张固定的对账表。
     *
     * @param days 回溯天数（1~30，按天粒度读 Redis 的按动作扣减累计）
     */
    public Map<String, Object> calibration(int days) {
        int span = Math.max(1, Math.min(days, 30));
        LocalDate today = LocalDate.now();
        LocalDateTime from = today.minusDays(span - 1L).atStartOfDay();

        // 预扣 credits：Redis 按天按动作累计（见 QuotaService#recordCharge）
        Map<String, Long> charged = new java.util.HashMap<>();
        for (int i = 0; i < span; i++) {
            quotaService.chargedCreditsByAction(today.minusDays(i))
                    .forEach((action, credits) -> charged.merge(action, credits, Long::sum));
        }

        double creditUnit = props.getCreditUnitYuan() > 0 ? props.getCreditUnitYuan() : 0.011;
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> row : usageEventMapper.sumByAction(from)) {
            String action = String.valueOf(row.get("action"));
            long calls = toLong(row.get("calls"));
            long costMicros = toLong(row.get("costMicros"));
            long chargedCredits = charged.getOrDefault(action, 0L);

            double costYuan = yuan(costMicros);
            double costPerCall = calls <= 0 ? 0 : costYuan / calls;
            long suggestedWeight = calls <= 0 ? 0
                    : Math.max(1, Math.round(costPerCall / creditUnit));
            double chargedYuan = chargedCredits * creditUnit;
            // 收取倍数：>1 表示收得比实际贵（对毛利友好，对用户不友好），<1 表示在补贴用户
            Double chargedRatio = costYuan <= 0 ? null
                    : Math.round(chargedYuan / costYuan * 100) / 100.0;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("action", action);
            item.put("calls", calls);
            item.put("costYuan", costYuan);
            item.put("costPerCallYuan", Math.round(costPerCall * 10000) / 10000.0);
            item.put("chargedCredits", chargedCredits);
            item.put("chargedYuan", Math.round(chargedYuan * 10000) / 10000.0);
            item.put("chargedRatio", chargedRatio);
            item.put("configuredWeight", configuredWeight(action));
            item.put("suggestedWeight", suggestedWeight);
            rows.add(item);
        }

        // 对账必须取两源的并集：扣费发生在过滤器层、成本埋点在生成器层，
        // 「扣了费但模型调用没发生」（如请求在生成前抛错）只有 charged 没有 cost，
        // 只按 usage_events 出表会漏掉这类"多收的钱"——它正是对账要抓的偏差。
        for (Map.Entry<String, Long> entry : charged.entrySet()) {
            boolean already = rows.stream().anyMatch(r -> entry.getKey().equals(r.get("action")));
            if (already || entry.getValue() == null || entry.getValue() <= 0) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("action", entry.getKey());
            item.put("calls", 0L);
            item.put("costYuan", 0.0);
            item.put("costPerCallYuan", 0.0);
            item.put("chargedCredits", entry.getValue());
            item.put("chargedYuan", Math.round(entry.getValue() * creditUnit * 10000) / 10000.0);
            item.put("chargedRatio", null);
            item.put("configuredWeight", configuredWeight(entry.getKey()));
            item.put("suggestedWeight", 0L);
            rows.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("days", span);
        data.put("from", from.toString());
        data.put("creditUnitYuan", creditUnit);
        data.put("rows", rows);
        data.put("failOpenCount", quotaService.failOpenCount());
        return data;
    }

    private Integer configuredWeight(String action) {
        try {
            return props.weightOf(QuotaKind.valueOf(action));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static long toLong(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number n) return n.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static double yuan(long micros) {
        return BigDecimal.valueOf(micros)
                .divide(BigDecimal.valueOf(1_000_000L), 4, RoundingMode.HALF_UP)
                .doubleValue();
    }
}
