package com.edumerge.quota;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.entity.Document;
import com.edumerge.mapper.DocumentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 讲义容量闸门（套餐 {@code max_docs} 的执行者）。
 *
 * <p><b>为什么额度（credits）之外还需要容量限制</b>：credits 管的是「算力花多少」，
 * 容量管的是「占用多少存储与检索资源」。只有额度没有容量，Free 用户可以上传 500 本讲义、
 * 一本都不生成——服务器付出的是向量库与磁盘成本，却一分钱额度都没消耗。
 * 定价页把「8 本 / 50 本」写成了卖点，不执行等于虚假承诺。
 *
 * <p><b>计数口径</b>：只算「活跃」文档——已归档（archived=1）与已删除（逻辑删除）不计入。
 * 否则用户为了继续用就必须删数据，这是最招人恨的设计；归档即可腾出名额才是合理出口。
 */
@Slf4j
@Component
public class DocumentQuotaGuard {

    private final DocumentMapper documentMapper;
    private final EntitlementService entitlementService;

    public DocumentQuotaGuard(DocumentMapper documentMapper, EntitlementService entitlementService) {
        this.documentMapper = documentMapper;
        this.entitlementService = entitlementService;
    }

    /**
     * 校验是否还能新建文档。
     *
     * @throws QuotaExceededException {@code reason=DOC_LIMIT}（HTTP 402）
     */
    public void assertCanCreate(Long userId) {
        if (userId == null) {
            return;
        }
        PlanSnapshot plan = entitlementService.get(userId);
        if (plan.unlimited() || plan.maxDocs() <= 0) {
            return;
        }
        long active = countActive(userId);
        if (active >= plan.maxDocs()) {
            log.info("[容量墙] 文档数已达上限: userId={}, active={}, maxDocs={}, plan={}",
                    userId, active, plan.maxDocs(), plan.planCode());
            throw QuotaExceededException.docLimit((int) active, plan.maxDocs());
        }
    }

    /** 当前活跃文档数（管理端/定价页展示「已用 X/Y」用） */
    public long countActive(Long userId) {
        if (userId == null) {
            return 0;
        }
        Long count = documentMapper.selectCount(new LambdaQueryWrapper<Document>()
                .eq(Document::getUserId, userId)
                // archived 历史数据可能为 NULL，必须显式纳入"未归档"
                .and(w -> w.eq(Document::getArchived, 0).or().isNull(Document::getArchived)));
        return count == null ? 0 : count;
    }

    /** 容量使用情况快照（不抛异常） */
    public Capacity capacityOf(Long userId) {
        PlanSnapshot plan = entitlementService.get(userId);
        long used = countActive(userId);
        int limit = plan.unlimited() ? -1 : Math.max(0, plan.maxDocs());
        return new Capacity(used, limit, plan.unlimited());
    }

    /**
     * @param used      已用活跃文档数
     * @param limit     上限；-1 表示不限（ADMIN）
     * @param unlimited 是否豁免
     */
    public record Capacity(long used, int limit, boolean unlimited) {
    }
}
