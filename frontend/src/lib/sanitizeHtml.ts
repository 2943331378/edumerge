/**
 * 演示文稿 HTML 安全清洗 — 前端 DOMPurify 白名单层（服务端 jsoup 之后的第二道纵深）
 *
 * 白名单与服务端 HtmlSlideParser 对齐：
 * - 仅允许教学页面标签 + svg 动画元素
 * - 剥除 script/style/iframe/link、on* 事件属性
 * - 禁外部 http(s) URL（CDN/外链一律拒绝）
 *
 * 设计约束见 EDUMERGE-TECH-IMPLEMENTATION-PLAN D3/D9
 */
import DOMPurify from "dompurify";

/** 与后端 HtmlSlideParser.sanitize 白名单对齐 */
const SLIDE_ALLOWED_TAGS = [
  "h1", "h2", "h3", "h4", "p", "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td",
  "div", "span", "section", "mark", "pre", "code", "strong", "em", "br", "hr", "blockquote",
  "svg", "animate", "path", "circle", "rect", "line", "polyline", "polygon", "g", "text", "tspan",
  "defs", "title", "desc",
];

const SLIDE_ALLOWED_ATTR = [
  "class", "style", "data-anim", "id", "colspan", "rowspan", "align", "width", "height",
  // 通用 svg
  "viewBox", "preserveAspectRatio", "xmlns", "fill", "stroke", "stroke-width",
  "stroke-linecap", "stroke-linejoin", "opacity", "transform", "stroke-dasharray",
  "d", "x", "y", "cx", "cy", "r", "rx", "ry", "x1", "y1", "x2", "y2", "points", "dx", "dy",
  "font-size", "text-anchor", "font-weight",
  // animate 动画
  "attributeName", "from", "to", "dur", "repeatCount", "begin", "values", "keyTimes", "calcMode",
  "href", "name", "scope", "data-label",
];

/** 仅允许相对路径 / 锚点 / data:image；拒绝 http(s) 外链 */
const ALLOWED_URI_REGEXP = /^(?:#|\/|\.{1,2}\/|data:image)/i;

/** 空实现（SSR 安全：服务端不执行清洗，播放器仅在客户端构建 srcdoc） */
function noopSanitize(html: string): string {
  return html;
}

export function sanitizeSlideHtml(html: string): string {
  if (typeof window === "undefined") return noopSanitize(html); // SSR 安全
  return DOMPurify.sanitize(html, {
    ALLOWED_TAGS: SLIDE_ALLOWED_TAGS,
    ALLOWED_ATTR: SLIDE_ALLOWED_ATTR,
    ALLOWED_URI_REGEXP,
    FORBID_TAGS: ["script", "style", "iframe", "link", "object", "embed", "form", "input", "button", "meta", "base"],
    FORBID_ATTR: ["onerror", "onload", "onclick", "onmouseover", "onfocus", "onblur", "onchange", "onsubmit", "onkeydown", "onkeyup", "onkeypress", "ondblclick", "onmousedown", "onmouseup", "onmouseenter", "onmouseleave", "onwheel", "onanimationstart", "onanimationend", "onanimationiteration", "ontransitionend", "ontransitionstart"],
  });
}

/** 从 HTML 提取纯文本（用于旁白朗读，主文档提取避免访问 iframe opaque origin） */
export function extractSlideText(html: string, maxLen = 600): string {
  if (typeof document === "undefined") return "";
  const doc = new DOMParser().parseFromString(html, "text/html");
  let text = (doc.body?.textContent ?? "").replace(/\s+/g, " ").trim();
  if (text.length > maxLen) text = text.slice(0, maxLen) + "…";
  return text;
}

/**
 * 提取旁白讲解稿(div.narration 内文本)。
 * 生成器(Prompt)会为每页写口语化讲解; 播放器朗读优先用它, 而非干读正文。
 */
export function extractNarration(html: string): string {
  if (typeof document === "undefined") return "";
  const doc = new DOMParser().parseFromString(html, "text/html");
  const node = doc.querySelector(".narration");
  if (!node) return "";
  return (node.textContent ?? "").replace(/\s+/g, " ").trim();
}
