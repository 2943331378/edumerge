package com.edumerge.quota;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.edumerge.common.exception.BusinessException;
import com.edumerge.entity.RedeemCode;
import com.edumerge.entity.RedeemRecord;
import com.edumerge.mapper.RedeemCodeMapper;
import com.edumerge.mapper.RedeemRecordMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 兑换码服务（Phase B）。
 *
 * <p><b>为什么是兑换码而不是支付</b>：这一步要验证的只有一件事——「有人愿意为这个付钱」。
 * 兑换码不需要商户号、不需要回调验签、不需要对账与退款流程，是绕开支付资质门槛
 * 唯一可行的验证路径。等兑换码月销跑起来，再上真实支付。
 *
 * <p><b>防超发</b>：次数扣减走条件 UPDATE（{@code used_count < max_uses}）并检查影响行数，
 * 不用「先 SELECT 再 UPDATE」——后者在并发下会超发。
 */
@Slf4j
@Service
public class RedeemService {

    /** 剔除 0/O/1/I/L 等易混淆字符，便于用户手抄与语音传达 */
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final int PART_LEN = 4;
    private static final int PARTS = 2;
    private static final int MAX_BATCH = 500;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter BATCH_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final RedeemCodeMapper codeMapper;
    private final RedeemRecordMapper recordMapper;
    private final EntitlementService entitlementService;
    private final com.edumerge.mapper.PlanMapper planMapper;

    public RedeemService(RedeemCodeMapper codeMapper,
                         RedeemRecordMapper recordMapper,
                         EntitlementService entitlementService,
                         com.edumerge.mapper.PlanMapper planMapper) {
        this.codeMapper = codeMapper;
        this.recordMapper = recordMapper;
        this.entitlementService = entitlementService;
        this.planMapper = planMapper;
    }

    /**
     * 批量生成兑换码。
     *
     * @param count        生成数量（1~500）
     * @param planCode     授予的套餐
     * @param durationDays 每次兑换赠送天数
     * @param maxUses      每个码可用次数
     * @param expireAt     码失效时间（null = 永久）
     * @param note         备注
     * @param createdBy    操作人
     */
    @Transactional
    public List<String> generate(int count, String planCode, int durationDays, int maxUses,
                                 LocalDateTime expireAt, String note, Long createdBy) {
        if (count < 1 || count > MAX_BATCH) {
            throw new BusinessException(400, "单批生成数量需在 1~" + MAX_BATCH + " 之间");
        }
        if (durationDays < 1 || durationDays > 3650) {
            throw new BusinessException(400, "赠送天数需在 1~3650 之间");
        }
        if (maxUses < 1 || maxUses > 1000) {
            throw new BusinessException(400, "每码可用次数需在 1~1000 之间");
        }
        // 必须校验套餐真实存在：否则生成出的码兑换时会静默回落 FREE——
        // 用户看到"兑换成功"却什么都没有，码还被消耗掉了。
        com.edumerge.entity.Plan plan = planMapper.selectOne(
                new LambdaQueryWrapper<com.edumerge.entity.Plan>()
                        .eq(com.edumerge.entity.Plan::getCode, planCode));
        if (plan == null) {
            throw new BusinessException(400, "套餐不存在：" + planCode);
        }
        if ("FREE".equalsIgnoreCase(planCode)) {
            throw new BusinessException(400, "免费档无需激活码");
        }
        String batchNo = "B" + LocalDateTime.now().format(BATCH_FMT);
        List<String> created = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            created.add(insertWithRetry(batchNo, planCode, durationDays, maxUses, expireAt, note, createdBy));
        }
        log.info("[兑换码] 批量生成: batch={}, count={}, plan={}, days={}, maxUses={}",
                batchNo, created.size(), planCode, durationDays, maxUses);
        return created;
    }

    private String insertWithRetry(String batchNo, String planCode, int durationDays, int maxUses,
                                   LocalDateTime expireAt, String note, Long createdBy) {
        for (int attempt = 0; attempt < 5; attempt++) {
            String code = newCode();
            RedeemCode entity = RedeemCode.builder()
                    .code(code)
                    .planCode(planCode)
                    .durationDays(durationDays)
                    .maxUses(maxUses)
                    .usedCount(0)
                    .expireAt(expireAt)
                    .status("ACTIVE")
                    .batchNo(batchNo)
                    .note(note)
                    .createdBy(createdBy)
                    .build();
            try {
                codeMapper.insert(entity);
                return code;
            } catch (DuplicateKeyException e) {
                log.warn("[兑换码] 码值碰撞，重试第 {} 次: {}", attempt + 1, code);
            }
        }
        throw new BusinessException(500, "兑换码生成失败，请重试");
    }

    /** 8 位随机码，32^8 ≈ 1.1e12 组合 */
    private String newCode() {
        StringBuilder sb = new StringBuilder("EM");
        for (int part = 0; part < PARTS; part++) {
            sb.append('-');
            for (int i = 0; i < PART_LEN; i++) {
                sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
        }
        return sb.toString();
    }

    /**
     * 用户兑换。
     *
     * @return planCode / grantedDays / expireAt / message
     */
    @Transactional
    public Map<String, Object> redeem(Long userId, String rawCode) {
        String code = normalize(rawCode);
        if (code.isEmpty()) {
            throw new BusinessException(400, "请输入兑换码");
        }

        RedeemCode rc = codeMapper.selectOne(new LambdaQueryWrapper<RedeemCode>()
                .eq(RedeemCode::getCode, code));
        if (rc == null) {
            throw new BusinessException(400, "兑换码不存在，请检查是否输错");
        }
        if (!"ACTIVE".equals(rc.getStatus())) {
            throw new BusinessException(400, "该兑换码已停用");
        }
        LocalDateTime now = LocalDateTime.now();
        if (rc.getExpireAt() != null && !rc.getExpireAt().isAfter(now)) {
            throw new BusinessException(400, "该兑换码已过期");
        }
        if (rc.getUsedCount() != null && rc.getMaxUses() != null
                && rc.getUsedCount() >= rc.getMaxUses()) {
            throw new BusinessException(400, "该兑换码已被兑换完");
        }

        // 幂等：同一用户同一码只能兑一次（DB 唯一索引是最后防线）
        Long already = recordMapper.selectCount(new LambdaQueryWrapper<RedeemRecord>()
                .eq(RedeemRecord::getCode, code)
                .eq(RedeemRecord::getUserId, userId));
        if (already != null && already > 0) {
            throw new BusinessException(400, "你已兑换过该码，无需重复兑换");
        }

        // 原子占用次数：影响行数为 0 说明刚好被并发抢完
        int affected = codeMapper.tryConsume(code, now);
        if (affected == 0) {
            throw new BusinessException(400, "兑换失败，该码可能刚被抢完，请稍后重试");
        }

        LocalDateTime until = entitlementService.grant(userId, rc.getPlanCode(),
                rc.getDurationDays(), "REDEEM");

        recordMapper.insert(RedeemRecord.builder()
                .code(code)
                .userId(userId)
                .planCode(rc.getPlanCode())
                .grantedDays(rc.getDurationDays())
                .grantedUntil(until)
                .build());

        log.info("[兑换码] 兑换成功: userId={}, code={}, plan={}, days={}, until={}",
                userId, code, rc.getPlanCode(), rc.getDurationDays(), until);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("planCode", rc.getPlanCode());
        data.put("grantedDays", rc.getDurationDays());
        data.put("expireAt", until.toString());
        data.put("message", "兑换成功，已为你延长 " + rc.getDurationDays() + " 天 Pro 权益");
        return data;
    }

    /** 管理端列表（按创建时间倒序） */
    public List<Map<String, Object>> list(String status, String batchNo, int limit) {
        LambdaQueryWrapper<RedeemCode> qw = new LambdaQueryWrapper<RedeemCode>()
                .orderByDesc(RedeemCode::getCreatedAt);
        if (status != null && !status.isBlank()) {
            qw.eq(RedeemCode::getStatus, status);
        }
        if (batchNo != null && !batchNo.isBlank()) {
            qw.eq(RedeemCode::getBatchNo, batchNo);
        }
        qw.last("LIMIT " + Math.max(1, Math.min(limit, 500)));

        List<Map<String, Object>> rows = new ArrayList<>();
        for (RedeemCode rc : codeMapper.selectList(qw)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", rc.getId());
            item.put("code", rc.getCode());
            item.put("planCode", rc.getPlanCode());
            item.put("durationDays", rc.getDurationDays());
            item.put("maxUses", rc.getMaxUses());
            item.put("usedCount", rc.getUsedCount());
            item.put("expireAt", rc.getExpireAt() == null ? null : rc.getExpireAt().toString());
            item.put("status", rc.getStatus());
            item.put("batchNo", rc.getBatchNo());
            item.put("note", rc.getNote());
            item.put("createdAt", rc.getCreatedAt() == null ? null : rc.getCreatedAt().toString());
            rows.add(item);
        }
        return rows;
    }

    /** 启用/停用兑换码 */
    public void updateStatus(Long id, String status) {
        if (!"ACTIVE".equals(status) && !"DISABLED".equals(status)) {
            throw new BusinessException(400, "状态只能是 ACTIVE 或 DISABLED");
        }
        RedeemCode update = RedeemCode.builder().id(id).status(status).build();
        codeMapper.updateById(update);
        log.info("[兑换码] 状态变更: id={}, status={}", id, status);
    }

    /** 兑换统计（管理端看板） */
    public Map<String, Object> stats() {
        long total = codeMapper.selectCount(null);
        long disabled = codeMapper.selectCount(new LambdaQueryWrapper<RedeemCode>()
                .eq(RedeemCode::getStatus, "DISABLED"));
        long redeemed = recordMapper.selectCount(null);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("totalCodes", total);
        data.put("disabledCodes", disabled);
        data.put("redeemRecords", redeemed);
        return data;
    }

    /**
     * 归一化用户输入：大小写、空格、横线、全角字符都不应影响兑换。
     * 统一转成 {@code EM-XXXX-XXXX} 的存储形态。
     */
    private String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        int expected = 2 + PART_LEN * PARTS;
        if (s.length() == expected && s.startsWith("EM")) {
            StringBuilder sb = new StringBuilder("EM");
            for (int i = 0; i < PARTS; i++) {
                sb.append('-').append(s, 2 + i * PART_LEN, 2 + (i + 1) * PART_LEN);
            }
            return sb.toString();
        }
        return s;
    }
}
