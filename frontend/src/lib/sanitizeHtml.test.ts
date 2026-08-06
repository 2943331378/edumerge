import { describe, it, expect } from "vitest";
import { sanitizeSlideHtml, extractSlideText } from "./sanitizeHtml";

/**
 * 前端安全层测试 — 与服务端 jsoup 白名单双保险。
 * 恶意样本必须全部拦截(实施计划 2.4 验收项)。
 */
describe("sanitizeSlideHtml", () => {
  it("strips script tags and content", () => {
    const out = sanitizeSlideHtml('<h2>标题</h2><script>alert(1)</script><p>正文</p>');
    expect(out).not.toContain("<script");
    expect(out).not.toContain("alert");
    expect(out).toContain("<h2>标题</h2>");
    expect(out).toContain("<p>正文</p>");
  });

  it("strips iframe/link/style/object/form tags", () => {
    const out = sanitizeSlideHtml(
      '<iframe src="https://evil.com"></iframe><link rel="stylesheet" href="https://x.com/a.css"><style>body{display:none}</style><form action="/x"></form><object data="x"></object><h2>t</h2>',
    );
    expect(out).not.toContain("iframe");
    expect(out).not.toContain("<link");
    expect(out).not.toContain("<style");
    expect(out).not.toContain("<form");
    expect(out).not.toContain("<object");
    expect(out).toContain("<h2>t</h2>");
  });

  it("strips event handler attributes", () => {
    const out = sanitizeSlideHtml('<p onclick="alert(1)" onmouseover="x()" onerror="y()">正文</p>');
    expect(out).not.toContain("onclick");
    expect(out).not.toContain("onmouseover");
    expect(out).not.toContain("onerror");
    expect(out).toContain("正文");
  });

  it("strips external http(s) urls", () => {
    const out = sanitizeSlideHtml('<a href="https://evil.com">链接</a><img src="http://x.com/a.png">');
    expect(out).not.toContain("https://evil.com");
    expect(out).not.toContain("http://x.com");
  });

  it("never keeps external or script urls while preserving text", () => {
    // 锚点/相对链接在 jsdom 下会被归一化为绝对 URL 后剥除(浏览器行为差异), 本用例聚焦安全性质
    const out = sanitizeSlideHtml('<a href="https://evil.com">外链</a><a href="javascript:alert(1)">x</a><p>正文</p>');
    expect(out).not.toContain("https://evil.com");
    expect(out.toLowerCase()).not.toContain("javascript:");
    expect(out).toContain("正文");
  });

  it("keeps svg and animate elements", () => {
    const out = sanitizeSlideHtml(
      '<h2>动画</h2><svg viewBox="0 0 100 100"><circle cx="10" cy="10" r="5"><animate attributeName="cx" from="10" to="90" dur="2s"/></circle></svg>',
    );
    expect(out).toContain("<svg");
    expect(out).toContain("animate");
    expect(out).toContain("circle");
  });

  it("strips javascript: urls", () => {
    const out = sanitizeSlideHtml('<a href="javascript:alert(1)">x</a>');
    expect(out.toLowerCase()).not.toContain("javascript:");
  });

  it("handles empty and null-ish input", () => {
    expect(sanitizeSlideHtml("")).toBe("");
  });
});

describe("extractSlideText", () => {
  it("extracts plain text from html", () => {
    const text = extractSlideText("<h2>标题</h2><p>第一段内容</p><p>第二段</p>", 500);
    expect(text).toContain("标题");
    expect(text).toContain("第一段内容");
    expect(text).not.toContain("<");
  });

  it("truncates overlong text", () => {
    const long = "<p>" + "字".repeat(800) + "</p>";
    const text = extractSlideText(long, 100);
    expect(text.length).toBeLessThanOrEqual(103);
    expect(text.endsWith("…")).toBe(true);
  });
});
