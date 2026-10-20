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

    public QuotaAdminService(UserMapper userMapper,
                             QuotaService quotaService,
                             EntitlementService entitlementService,
                             UsageEventMapper usageEventMapper,
                             UsageMeter usageMeter) {
        this.userMapper = userMapper;
        this.quotaService = quotaService;
        this.entitlementService = entitlementService;
        this.usageEventMapper = usageEventMapper;
        this.usageMeter = usageMeter;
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
        return data;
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
