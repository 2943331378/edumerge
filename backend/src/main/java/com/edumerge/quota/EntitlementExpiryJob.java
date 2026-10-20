package com.edumerge.quota;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 权益到期降级任务。
 *
 * <p>每天 00:05 扫一次已过期权益，把 {@code plan_code} 归位为 FREE。
 *
 * <p><b>为什么还要定时任务</b>：{@link EntitlementService#get(Long)} 在读的时候
 * 已经会把过期权益当 FREE 处理，所以功能上不跑也不会错。这个任务是为了让<b>数据</b>与
 * 事实一致——否则管理端的档位分布、Pro 用户数会永远停在过期那一天。
 *
 * <p>反过来也不行：只靠定时任务、不做读取时判断，会让「今晚 23:59 到期」的用户
 * 在次日 00:04 前继续白嫖 Pro 能力。两者都要有。
 */
@Slf4j
@Component
public class EntitlementExpiryJob {

    private final EntitlementService entitlementService;

    public EntitlementExpiryJob(EntitlementService entitlementService) {
        this.entitlementService = entitlementService;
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
}
