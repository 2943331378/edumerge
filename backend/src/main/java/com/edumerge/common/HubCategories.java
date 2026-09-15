package com.edumerge.common;

import java.util.List;

/**
 * 资料广场预定义分类（避免自由文本产生「408 / 408统考 / 计算机」等脏分类）。
 * 广场筛选、分享、审核均以此为准。
 */
public final class HubCategories {

    private HubCategories() {}

    public static final List<String> ALL = List.of(
            "408",
            "数学一",
            "数学二",
            "英语一",
            "英语二",
            "政治",
            "专业课",
            "四六级",
            "期末复习",
            "其他"
    );

    /** 校验并规整分类：空 → null（不分类）；非法 → 抛出提示 */
    public static String validate(String category) {
        if (category == null || category.isBlank()) return null;
        String trimmed = category.trim();
        if (!ALL.contains(trimmed)) {
            throw new IllegalArgumentException("分类不合法，请从预定义分类中选择");
        }
        return trimmed;
    }
}
