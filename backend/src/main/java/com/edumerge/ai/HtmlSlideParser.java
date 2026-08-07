package com.edumerge.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.regex.Pattern;

/**
 * HTML 幻灯片解析与安全清洗工具。
 *
 * 职责：
 * 1. 从 LLM 原始输出中提取 ```html 围栏内容（LLM 直出 HTML 而非 JSON，规避转义损坏）
 * 2. 用 jsoup Safelist 白名单清洗（禁 script/style/iframe/link/事件属性/外部 URL）
 * 3. 单页校验（非空 / 尺寸上限 / 含 h2 标题）
 * 4. 提取页内动画标记（data-anim / .anim），供播放器预登记
 *
 * 设计约束（见 EDUMERGE-TECH-IMPLEMENTATION-PLAN D2/D3/R3）：
 * - 动画一律走约定标记（class="anim" / data-anim），LLM 不输出 JS
 * - 服务端先清洗（本类），前端播放器加载前再走 DOMPurify，双层纵深
 */
public final class HtmlSlideParser {

    /** 单页 HTML 尺寸上限(8KB)，防 LLM 输出超长或堆料 */
    public static final int MAX_HTML_LEN = 8 * 1024;

    /** 默认页面大纲(LLM 大纲生成失败时的降级标题) */
    public static final String[] FALLBACK_OUTLINE = {
            "概念引入", "核心定义", "机制原理", "关键流程",
            "典型示例", "易错辨析", "应用场景", "总结回顾"
    };

    /** 动画标记 JSON 序列化(ObjectMapper 线程安全, 规避手工拼接遇控制字符生成非法 JSON) */
    private static final ObjectMapper ANIM_MAPPER = new ObjectMapper();

    private static final Pattern FENCE = Pattern.compile("```(?:html)?\\s*\\r?\\n(.*?)\\r?\\n?```", Pattern.DOTALL);

    private static final Pattern EXT_URL = Pattern.compile("(?i)\\b(?:src|href|poster|background)\\s*=\\s*['\"]\\s*(?:https?:)?//");

    /** 危险内容快速预检(清洗前拦截, 早失败早重试) */
    private static final Pattern DANGEROUS = Pattern.compile(
            "(?i)<\\s*script\\b|<\\s*/\\s*script\\s*>|<\\s*iframe\\b|<\\s*link\\b|<\\s*style\\b|" +
            "\\son\\w+\\s*=|javascript\\s*:",
            Pattern.DOTALL);

    private HtmlSlideParser() {}

    /** 从 LLM 原始输出提取 ```html 围栏内容; 无围栏则尝试整体按 HTML 处理(宽松) */
    public static String extractFencedHtml(String raw) {
        if (raw == null) return null;
        var m = FENCE.matcher(raw);
        if (m.find()) {
            String html = m.group(1).trim();
            return html.isEmpty() ? null : html;
        }
        // 无围栏: 截取从第一个 < 开始的部分(容错 LLM 忘写围栏)
        int lt = raw.indexOf('<');
        if (lt >= 0) {
            String html = raw.substring(lt).trim();
            return html.isEmpty() ? null : html;
        }
        return null;
    }

    /**
     * jsoup Safelist 白名单清洗：
     * - 仅允许教学页面需要的标签
     * - 剥除 script/style/iframe/link 及内容、on* 事件属性
     * - 外部 URL(src/href) 剥除(禁 CDN/外链, 见 R5)
     */
    public static String sanitize(String html) {
        if (html == null || html.isBlank()) return "";
        Safelist safelist = Safelist.none()
                .addTags("h1", "h2", "h3", "h4", "p", "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td",
                        "div", "span", "section", "mark", "pre", "code", "strong", "em", "br", "hr", "blockquote",
                        "svg", "animate", "path", "circle", "rect", "line", "polyline", "polygon", "g", "text", "tspan",
                        "defs", "title", "desc")
                .addAttributes(":all", "class", "style", "data-anim", "id", "colspan", "rowspan", "align", "width", "height")
                .addAttributes("a", "href", "name")
                .addAttributes("svg", "viewBox", "preserveAspectRatio", "xmlns", "fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "opacity", "transform")
                .addAttributes("animate", "attributeName", "from", "to", "dur", "repeatCount", "begin", "fill", "values", "keyTimes", "calcMode")
                .addAttributes("path", "d", "fill", "stroke", "stroke-width", "opacity", "transform", "stroke-dasharray")
                .addAttributes("circle", "cx", "cy", "r", "fill", "stroke", "stroke-width", "opacity")
                .addAttributes("rect", "x", "y", "width", "height", "rx", "ry", "fill", "stroke", "stroke-width", "opacity")
                .addAttributes("line", "x1", "y1", "x2", "y2", "stroke", "stroke-width", "stroke-dasharray")
                .addAttributes("polyline", "points", "fill", "stroke", "stroke-width")
                .addAttributes("polygon", "points", "fill", "stroke", "stroke-width")
                .addAttributes("g", "fill", "stroke", "stroke-width", "opacity", "transform")
                .addAttributes("text", "x", "y", "dx", "dy", "fill", "font-size", "text-anchor", "font-weight")
                .addAttributes("tspan", "x", "dy", "fill", "font-size")
                .addAttributes("mark", "class")
                .addAttributes("pre", "class")
                .addAttributes("code", "class")
                .addAttributes("th", "scope")
                .addAttributes("td", "data-label")
                .addProtocols("a", "href", "#")
                .preserveRelativeLinks(true);

        String cleaned = Jsoup.clean(html, safelist);
        // 二次防线: 剥除残留的外部 URL 属性(jsoup 默认保留相对/片段, 双保险)
        if (EXT_URL.matcher(cleaned).find()) {
            cleaned = stripExternalUrls(cleaned);
        }
        return cleaned.trim();
    }

    /** 兜底: 正则剥除 src/href 指向 http(s) 的属性(jsoup 清洗后的残余防御) */
    private static String stripExternalUrls(String html) {
        return EXT_URL.matcher(html).replaceAll(m -> {
            String attr = m.group(1) == null ? "src" : m.group(1);
            return " " + attr + "=\"\"";
        });
    }

    /** 危险内容预检(供生成流程尽早重试, 避免把脏输出落库) */
    public static boolean containsDangerous(String raw) {
        return raw != null && DANGEROUS.matcher(raw).find();
    }

    /** 单页校验 */
    public record ParseResult(String html, String error) {
        public boolean ok() { return error == null; }
    }

    public static ParseResult validate(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return new ParseResult(null, "页面内容为空");
        }
        if (sanitizedHtml.length() > MAX_HTML_LEN) {
            return new ParseResult(null, "页面超出大小上限(" + MAX_HTML_LEN + ")");
        }
        if (!hasHeading(sanitizedHtml)) {
            return new ParseResult(null, "页面缺少 h2 标题");
        }
        return new ParseResult(sanitizedHtml, null);
    }

    private static boolean hasHeading(String html) {
        try {
            Document doc = Jsoup.parse(html);
            return doc.selectFirst("h1,h2,h3,h4") != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 提取页内动画标记, 返回 JSON 字符串（播放器据此预登记步数，避免运行时扫描）。
     * 形如: {"revealCount":3,"pageAnims":["fade-in","slide-up"]}
     * 用 Jackson 序列化: LLM 输出的 data-anim 值可能含换行/引号/控制字符,
     * 手工拼接会生成非法 JSON 导致 MySQL JSON 列插入失败、整篇生成中断。
     */
    public static String extractAnimMarkers(String sanitizedHtml) {
        try {
            Document doc = Jsoup.parse(sanitizedHtml);
            int revealCount = doc.select(".anim").size();
            LinkedHashSet<String> pageAnims = new LinkedHashSet<>();
            for (Element e : doc.select("[data-anim]")) {
                String v = e.attr("data-anim");
                if (!v.isBlank()) pageAnims.add(v.trim());
            }
            if (revealCount == 0 && pageAnims.isEmpty()) return null;
            LinkedHashMap<String, Object> marker = new LinkedHashMap<>();
            marker.put("revealCount", revealCount);
            marker.put("pageAnims", new ArrayList<>(pageAnims));
            return ANIM_MAPPER.writeValueAsString(marker);
        } catch (Exception e) {
            return null;
        }
    }
}
