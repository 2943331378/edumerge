package com.edumerge.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HtmlSlideParser 单元测试 — 安全清洗是上线硬门禁(见实施计划 2.4), 用例必须全绿
 */
class HtmlSlideParserTest {

    // ═══════ 围栏提取 ═══════

    @Test
    void extractFencedHtml_normalFence() {
        String raw = "好的，以下是幻灯片：\n```html\n<h2>标题</h2>\n<p>内容</p>\n```\n希望有帮助";
        String html = HtmlSlideParser.extractFencedHtml(raw);
        assertNotNull(html);
        assertTrue(html.contains("<h2>标题</h2>"));
        assertFalse(html.contains("```"));
    }

    @Test
    void extractFencedHtml_fenceWithLanguageLabel() {
        String raw = "```html\n<h2>A</h2>\n```";
        String html = HtmlSlideParser.extractFencedHtml(raw);
        assertNotNull(html);
        assertEquals("<h2>A</h2>", html);
    }

    @Test
    void extractFencedHtml_noFence_fallsBackToFirstTag() {
        String raw = "前导废话 <h2>B</h2><p>正文</p> 结尾";
        String html = HtmlSlideParser.extractFencedHtml(raw);
        assertNotNull(html);
        assertTrue(html.startsWith("<h2>B</h2>"));
    }

    @Test
    void extractFencedHtml_noHtml_returnsNull() {
        assertNull(HtmlSlideParser.extractFencedHtml("没有任何 HTML 标签的纯文本"));
        assertNull(HtmlSlideParser.extractFencedHtml(null));
    }

    // ═══════ 危险内容预检 ═══════

    @Test
    void containsDangerous_detectsScript() {
        assertTrue(HtmlSlideParser.containsDangerous("<script>alert(1)</script><h2>x</h2>"));
    }

    @Test
    void containsDangerous_detectsIframe() {
        assertTrue(HtmlSlideParser.containsDangerous("<iframe src=\"https://evil.com\"></iframe>"));
    }

    @Test
    void containsDangerous_detectsEventAttr() {
        assertTrue(HtmlSlideParser.containsDangerous("<img src=x onerror=alert(1)>"));
    }

    @Test
    void containsDangerous_detectsJavascriptUrl() {
        assertTrue(HtmlSlideParser.containsDangerous("<a href=\"javascript:alert(1)\">x</a>"));
    }

    @Test
    void containsDangerous_cleanHtml_returnsFalse() {
        assertFalse(HtmlSlideParser.containsDangerous("<h2>标题</h2><p>正常内容</p>"));
    }

    // ═══════ sanitize 白名单 ═══════

    @Test
    void sanitize_stripsScriptTagAndContent() {
        String in = "<h2>标题</h2><script>alert(1)</script><p>正文</p>";
        String out = HtmlSlideParser.sanitize(in);
        assertFalse(out.contains("<script"));
        assertFalse(out.contains("alert"));
        assertTrue(out.contains("<h2>标题</h2>"));
        assertTrue(out.contains("<p>正文</p>"));
    }

    @Test
    void sanitize_stripsStyleAndLinkTags() {
        String in = "<style>body{display:none}</style><link rel=\"stylesheet\" href=\"https://cdn.x.com/a.css\"><h2>t</h2>";
        String out = HtmlSlideParser.sanitize(in);
        assertFalse(out.contains("<style"));
        assertFalse(out.contains("<link"));
        assertTrue(out.contains("<h2>t</h2>"));
    }

    @Test
    void sanitize_stripsEventAttributes() {
        String in = "<p onclick=\"alert(1)\" onmouseover=\"x()\">正文</p>";
        String out = HtmlSlideParser.sanitize(in);
        assertFalse(out.contains("onclick"));
        assertFalse(out.contains("onmouseover"));
        assertTrue(out.contains("正文"));
    }

    @Test
    void sanitize_stripsExternalUrls() {
        String in = "<a href=\"https://evil.com\">链接</a><img src=\"http://x.com/a.png\">";
        String out = HtmlSlideParser.sanitize(in);
        assertFalse(out.contains("https://evil.com"));
        assertFalse(out.contains("http://x.com"));
        // 相对/锚点链接保留
        String in2 = "<a href=\"#part2\">锚点</a>";
        String out2 = HtmlSlideParser.sanitize(in2);
        assertTrue(out2.contains("#part2"));
    }

    @Test
    void sanitize_keepsSvgAndAnimMarkers() {
        String in = "<h2>动画</h2><svg viewBox=\"0 0 100 100\"><circle cx=\"10\" cy=\"10\" r=\"5\"><animate attributeName=\"cx\" from=\"10\" to=\"90\" dur=\"2s\"/></circle></svg><p class=\"anim\">步骤1</p>";
        String out = HtmlSlideParser.sanitize(in);
        assertTrue(out.contains("<svg"));
        assertTrue(out.contains("<circle"));
        assertTrue(out.contains("animate"));
        assertTrue(out.contains("class=\"anim\""));
    }

    // ═══════ validate ═══════

    @Test
    void validate_empty_returnsError() {
        assertFalse(HtmlSlideParser.validate("").ok());
        assertFalse(HtmlSlideParser.validate(null).ok());
    }

    @Test
    void validate_tooLarge_returnsError() {
        StringBuilder sb = new StringBuilder("<h2>t</h2>");
        while (sb.length() <= HtmlSlideParser.MAX_HTML_LEN) sb.append("a");
        assertFalse(HtmlSlideParser.validate(sb.toString()).ok());
    }

    @Test
    void validate_missingHeading_returnsError() {
        assertFalse(HtmlSlideParser.validate("<p>没有标题</p>").ok());
    }

    @Test
    void validate_ok() {
        assertTrue(HtmlSlideParser.validate("<h2>标题</h2><p>内容</p>").ok());
    }

    // ═══════ 动画标记提取 ═══════

    @Test
    void extractAnimMarkers_countsRevealsAndPageAnims() {
        String html = "<h2>t</h2><section data-anim=\"fade-in\"><p class=\"anim\">a</p><p class=\"anim\">b</p></section>";
        String json = HtmlSlideParser.extractAnimMarkers(html);
        assertNotNull(json);
        assertTrue(json.contains("\"revealCount\":2"));
        assertTrue(json.contains("\"fade-in\""));
    }

    @Test
    void extractAnimMarkers_noAnim_returnsNull() {
        assertNull(HtmlSlideParser.extractAnimMarkers("<h2>t</h2><p>无动画</p>"));
    }

    @Test
    void extractAnimMarkers_dataAnimWithControlChars_returnsValidJson() {
        // LLM 输出的 data-anim 值含换行/引号/反斜杠/中文 — 手工拼接会生成非法 JSON, MySQL JSON 列拒绝
        String html = "<h2>t</h2><section data-anim=\"fade\\nin\n\"><p class=\"anim\">a</p>"
                + "<section data-anim=\"slide\\\"up\">b</section><p data-anim=\"中文值\">c</p>";
        String json = HtmlSlideParser.extractAnimMarkers(html);
        assertNotNull(json);
        // 必须可被 Jackson 反序列化为合法 JSON(与 MySQL JSON 列同一套校验)
        assertDoesNotThrow(() -> new ObjectMapper().readTree(json));
        assertTrue(json.contains("\"revealCount\":1"));
    }
}
