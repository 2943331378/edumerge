package com.edumerge.quota;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 用户当前权益快照。
 *
 * @param planCode      FREE / PRO_MONTH / ... / ADMIN
 * @param expireAt      付费档到期时间；FREE 为 null
 * @param dailyCredits  每日额度（credits）
 * @param maxDocs       活跃文档上限
 * @param features      能力开关（lecture / slides / exam / essay）
 * @param unlimited     ADMIN 豁免：不扣配额、不限能力
 */
public record PlanSnapshot(
        String planCode,
        LocalDateTime expireAt,
        int dailyCredits,
        int maxDocs,
        Set<String> features,
        boolean unlimited
) {

    public static PlanSnapshot free(int dailyCredits, int maxDocs) {
        return new PlanSnapshot("FREE", null, dailyCredits, maxDocs,
                Set.of("exam", "essay"), false);
    }

    public static PlanSnapshot admin() {
        return new PlanSnapshot("ADMIN", null, Integer.MAX_VALUE, Integer.MAX_VALUE,
                Set.of("lecture", "slides", "exam", "essay"), true);
    }

    /** 是否具备某项能力（ADMIN 恒 true） */
    public boolean hasFeature(String feature) {
        return unlimited || features.contains(feature);
    }

    /** 该动作是否被能力墙拦住（如 Free 层的讲解文稿 / 演示文稿） */
    public boolean allows(QuotaKind kind) {
        if (unlimited) return true;
        return switch (kind) {
            case LECTURE_GEN -> hasFeature("lecture");
            case SLIDE_GEN -> hasFeature("slides");
            default -> true;
        };
    }
}
