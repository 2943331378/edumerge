package com.edumerge.quota;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.Notification;
import com.edumerge.entity.UserEntitlement;
import com.edumerge.mapper.NotificationMapper;
import com.edumerge.service.NotificationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 权益到期任务：降级 + 提醒。
 *
 * <p>每天 00:05 扫一次已过期权益，把 {@code plan_code} 归位为 FREE。
 *
 * <p><b>为什么还要定时任务</b>：{@link EntitlementService#get(Long)} 在读的时候
 * 已经会把过期权益当 FREE 处理，所以功能上不跑也不会错。这个任务是为了让<b>数据</b>与
 * 事实一致——否则管理端的档位分布、Pro 用户数会永远停在过期那一天。
 *
 * <p>反过来也不行：只靠定时任务、不做读取时判断，会让「今晚 23:59 到期」的用户
 * 在次日 00:04 前继续白嫖 Pro 能力。两者都要有。
 *
 * <p><b>到期前提醒</b>（每天 09:00）：T-3 / T-1 各提醒一次。没有提醒的到期体验是
 * 「某天讲解功能突然点不动」，用户第一反应是产品坏了而不是该续费了——这是续费转化
 * 最高、成本最低的一个触点，不能省。
 */
@Slf4j
@Component
public class EntitlementExpiryJob {

    /** 同一用户 12 小时内不重复提醒（防止任务被手动触发/多实例重复跑） */
    private static final long REMIND_DEDUPE_HOURS = 12;
    private static final String NOTIFY_TYPE = "ENTITLEMENT_EXPIRING";

    private final EntitlementService entitlementService;
    private final NotificationService notificationService;
    private final NotificationMapper notificationMapper;

    public EntitlementExpiryJob(EntitlementService entitlementService,
                                NotificationService notificationService,
                                NotificationMapper notificationMapper) {
        this.entitlementService = entitlementService;
        this.notificationService = notificationService;
        this.notificationMapper = notificationMapper;
    }

    @Scheduled(cron = "0 5 0 * * ?")
    public void downgradeExpired() {
        try {
            int count = entitlementService.downgradeExpired();
            if (count > 0) {
                log.info("[权益] 定时降级完成: {} 个用户已回落 FREE", count);
            }
        } catch (Exception e) {
            // 单次失败不影响主流程，次日会重试；不抛出以免污染调度线程
            log.error("[权益] 定时降级失败: {}", e.getMessage(), e);
        }
    }

    /** 每天 09:00 发到期提醒（T-3 / T-1） */
    @Scheduled(cron = "0 0 9 * * ?")
    public void remindExpiring() {
        try {
            List<UserEntitlement> expiring = entitlementService.listExpiringBetween(
                    LocalDateTime.now(), LocalDateTime.now().plusDays(4));
            int sent = 0;
            for (UserEntitlement e : expiring) {
                long daysLeft = daysLeft(e.getExpireAt());
                if (daysLeft != 1 && daysLeft != 3) {
                    continue;
                }
                if (alreadyNotified(e.getUserId())) {
                    continue;
                }
                String title = daysLeft == 1 ? "Pro 权益明天到期" : "Pro 权益还有 3 天到期";
                String content = "你的 Pro 权益将于 " + e.getExpireAt().toLocalDate()
                        + " 到期（剩 " + daysLeft + " 天）。现在续期从原到期日顺延，不会浪费剩余天数。";
                notificationService.create(e.getUserId(), NOTIFY_TYPE, title, content, "/pricing");
                sent++;
            }
            if (sent > 0) {
                log.info("[权益] 到期提醒已发送: {} 条", sent);
            }
        } catch (Exception ex) {
            log.error("[权益] 到期提醒任务失败: {}", ex.getMessage(), ex);
        }
    }

    private long daysLeft(LocalDateTime expireAt) {
        long hours = Duration.between(LocalDateTime.now(), expireAt).toHours();
        return (long) Math.ceil(hours / 24.0);
    }

    private boolean alreadyNotified(Long userId) {
        Long count = notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getType, NOTIFY_TYPE)
                .ge(Notification::getCreatedAt, LocalDateTime.now().minusHours(REMIND_DEDUPE_HOURS)));
        return count != null && count > 0;
    }
}
