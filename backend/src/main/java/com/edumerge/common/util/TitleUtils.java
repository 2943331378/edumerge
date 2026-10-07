package com.edumerge.common.util;

import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 标题清洗与长度约束。
 *
 * <p>卡片组 / 笔记 / 计划等表的 title 列多为 VARCHAR(200)，而标题常直接来自模型输出
 * （Markdown 首个标题行）或前端拼接的大纲上下文，长度不可控：一旦超过列宽，
 * MySQL 会抛 DataTruncation 让整笔写入事务失败（生产曾出现“系统异常”）。
 * 所有标题写入点统一经此处收口。
 *
 * <p>不处理 C#、A* 这类标题内部合法符号，仅去掉行首装饰与首尾标记。
 */
public final class TitleUtils {

    /** 数据库 title 列通用上限（VARCHAR(200)） */
    public static final int DB_TITLE_MAX = 200;

    /** 展示型标题长度上限（卡片、列表标题的合理长度） */
    public static final int DISPLAY_TITLE_MAX = 60;

    /** 大纲节点编号前缀，如 "s1 "、"s1-1 " */
    private static final Pattern OUTLINE_ID_PREFIX = Pattern.compile("^s\\d+(?:-\\d+)*\\s+");

    /** Markdown 强调标记（成对出现），内部合法的 C# / A* 不受影响 */
    private static final Pattern EMPHASIS_MARKS = Pattern.compile("\\*\\*|__");

    /** 行首装饰符号（引用、标题井号、强调、列表符） */
    private static final Pattern LEADING_DECORATION = Pattern.compile("^[\\s>#*_~]+");

    /** 行尾装饰符号与空白 */
    private static final Pattern TRAILING_DECORATION = Pattern.compile("[\\s*_~`]+$");

    /** 可作为截断点的标点，优先在语义边界处断开 */
    private static final String BREAK_CHARS = "、，。；：!?,;:.)）】」》";

    private TitleUtils() {}

    /**
     * 清洗标题：压平空白、去 Markdown 装饰、去大纲编号前缀，超长则截断。
     *
     * @param raw    原始标题，可为 null
     * @param maxLen 允许的最大字符数（含省略号），需大于 0
     * @return 清洗后的标题；清洗后为空时返回 null（由调用方决定兜底文案）
     */
    public static String sanitize(String raw, int maxLen) {
        if (raw == null || maxLen <= 0) return null;
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll(" {2,}", " ")
                .trim();
        cleaned = EMPHASIS_MARKS.matcher(cleaned).replaceAll("");
        cleaned = LEADING_DECORATION.matcher(cleaned).replaceAll("");
        cleaned = TRAILING_DECORATION.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replace("`", "").trim();
        if (cleaned.isEmpty()) return null;
        cleaned = normalizeOutlineContext(cleaned);
        if (cleaned.length() <= maxLen) return cleaned;
        return truncate(cleaned, maxLen);
    }

    /** 原始标题是否已超出允许长度（用于写入侧告警，只判断长度不做清洗） */
    public static boolean exceeds(String raw, int maxLen) {
        return raw != null && raw.length() > maxLen;
    }

    /**
     * 多章节拼接的上下文形如 "s1 传输层功能; s1-1 端口号分类; s2 TCP 首部"，
     * 作为标题展示时去掉大纲编号并把分号换成顿号。
     */
    private static String normalizeOutlineContext(String value) {
        if (value.indexOf(';') < 0 && value.indexOf('；') < 0) return value;
        String joined = Arrays.stream(value.split("[;；]"))
                .map(String::trim)
                .filter(part -> !part.isEmpty())
                .map(part -> OUTLINE_ID_PREFIX.matcher(part).replaceFirst(""))
                .filter(part -> !part.isEmpty())
                .collect(Collectors.joining("、"));
        return joined.isEmpty() ? value : joined;
    }

    private static String truncate(String value, int maxLen) {
        int keep = maxLen - 1; // 预留省略号
        String head = value.substring(0, Math.min(keep, value.length()));
        int cut = -1;
        for (int i = head.length() - 1; i >= 0; i--) {
            if (BREAK_CHARS.indexOf(head.charAt(i)) >= 0) {
                cut = i;
                break;
            }
        }
        // 断点过于靠前会丢失信息量，此时直接按长度硬截
        if (cut >= maxLen / 3) head = head.substring(0, cut);
        head = stripTrailingDecorations(head);
        if (!head.isEmpty() && Character.isHighSurrogate(head.charAt(head.length() - 1))) {
            head = head.substring(0, head.length() - 1);
        }
        return head + "…";
    }

    private static String stripTrailingDecorations(String value) {
        return TRAILING_DECORATION.matcher(value).replaceAll("");
    }
}
