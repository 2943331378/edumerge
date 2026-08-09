"use client";

import { memo, useEffect, useMemo, useRef } from "react";
import { useTheme } from "next-themes";

interface SlidePageFrameProps {
  html: string;
  /** 递增信号: 每次变化触发 iframe 内 step */
  stepSignal: number;
  /** 递增信号: 每次变化触发 iframe 内动画重置(重做本页用, 与 step 分离) */
  resetSignal?: number;
  /** iframe 内键盘按键转发(iframe 聚焦时按键事件不进父 window) */
  onFrameKeyDown?: (key: string) => void;
  onStateChange?: (state: { revealCount: number; stepIndex: number }) => void;
}

/**
 * 舞台内容样式 — 品牌板书风(见 DESIGN.md: 米白纸感 + 赤陶强调 + Playfair 衬线标题)。
 * 浅色 = 纸张模式(暖墨正文 + 琥珀高亮 + 暖灰表格); 暗色 = 品牌暖黑。
 * 色值取自 DESIGN.md token 的 oklch 值, 与主站 globals.css 一致。
 */
const LIGHT_BODY_STYLE = `
  * { box-sizing: border-box; }
  html, body { height: 100%; }
  body { font-family: system-ui, -apple-system, 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif;
         margin: 0; padding: 32px 44px; line-height: 1.7; color: oklch(0.20 0.03 50);
         background: oklch(0.97 0.008 75); /* surface-paper 纸张感 */
         overflow-y: auto; -webkit-font-smoothing: antialiased; }
  h1,h2,h3,h4 { font-family: "Playfair Display", "Noto Serif SC", Georgia, serif;
                font-weight: 600; letter-spacing: -0.01em; line-height: 1.3;
                color: oklch(0.32 0.08 45); }
  h2 { margin-top: 0; font-size: 1.6em; padding-bottom: 8px; border-bottom: 2px solid oklch(0.55 0.18 40 / 0.35); }
  h3 { font-size: 1.25em; }
  h4 { font-size: 1.05em; }
  p, ul, ol, table, pre, .mermaid-rendered { margin: 12px 0; }
  a { color: oklch(0.55 0.18 40); }
  table { border-collapse: collapse; width: 100%; }
  th,td { border: 1px solid oklch(0.85 0.02 60); padding: 8px 12px; font-size: 14px; }
  th { background: oklch(0.93 0.018 70); color: oklch(0.45 0.12 45); font-weight: 600; }
  pre { background: oklch(0.93 0.02 65); border: 1px solid oklch(0.88 0.02 60); padding: 12px 16px; border-radius: 8px; overflow-x: auto; font-size: 13px; }
  code { background: oklch(0.93 0.02 65); padding: 1px 5px; border-radius: 4px; font-size: 0.9em; }
  mark.hl { background: oklch(0.90 0.10 80 / 0.55); padding: 0 3px; border-radius: 3px; }
  /* 旁白(讲解稿)不参与页面展示 */
  .narration { display: none !important; }
  /* 动画: 逐步揭示 */
  .slide-hidden { opacity: 0 !important; }
  .anim { transition: opacity 350ms cubic-bezier(0.23, 1, 0.32, 1); }
  /* 动画: 页面级进入(播放器自动附加, 不依赖 LLM) */
  body.page-enter { animation: pageFade 420ms ease-out; }
  body.page-enter h2 { animation: titleUp 450ms ease-out; }
  .anim-enter-fade { animation: slideFade 420ms ease-out; }
  .anim-enter-up { animation: slideUp 450ms ease-out; }
  @keyframes pageFade { from { opacity: 0; } to { opacity: 1; } }
  @keyframes titleUp { from { opacity: 0; transform: translateY(14px); } to { opacity: 1; transform: none; } }
  @keyframes slideFade { from { opacity: 0; } to { opacity: 1; } }
  @keyframes slideUp { from { opacity: 0; transform: translateY(16px); } to { opacity: 1; transform: none; } }
  ::selection { background: oklch(0.90 0.10 80 / 0.45); }
  @media (prefers-reduced-motion: reduce) {
    body.page-enter,
    body.page-enter h2,
    .anim-enter-fade,
    .anim-enter-up { animation: none !important; }
    .anim { transition: opacity 150ms ease; }
  }
  .mermaid-rendered { display: flex; justify-content: center; overflow-x: auto; margin: 12px 0; }
  .mermaid-rendered svg { max-width: 100%; height: auto; }
  .mermaid-error { color: oklch(0.55 0.16 75); font-size: 13px; border: 1px dashed oklch(0.55 0.16 75 / 0.6); border-radius: 6px; padding: 8px 12px; }
  .row { display: flex; gap: 20px; }
  .row > div { flex: 1; }
  /* SVG 自适应: width=100% 固定 height 的 svg 会比例失真/溢出(LLM 常输出该组合);
     height:auto 让高度按 viewBox 等比推导, 内容不被横向压缩 */
  svg { max-width: 100%; height: auto; display: block; }
  /* 窄屏 .row 垂直堆叠: 双栏需各 ≥380px 才能完整显示固定宽 SVG(360px 级),
     低于 880px 容器双栏会被压缩(SVG 内容缩至 9-10px 文字, 用户反馈"内容挤在一起");
     640px 以下另减 body padding */
  @media (max-width: 880px) {
    .row { flex-direction: column; }
  }
  @media (max-width: 640px) {
    body { padding: 20px 24px; }
  }
`;

/** 暗色 = 品牌暖黑(oklch 0.16 0.015 50), 提亮赤陶与琥珀保证对比度 */
const DARK_BODY_STYLE = `
  * { box-sizing: border-box; }
  html, body { height: 100%; }
  body { font-family: system-ui, -apple-system, 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif;
         margin: 0; padding: 32px 44px; line-height: 1.7; color: oklch(0.94 0.01 65);
         background: oklch(0.16 0.015 50); /* 品牌暖黑 */
         overflow-y: auto; -webkit-font-smoothing: antialiased; }
  h1,h2,h3,h4 { font-family: "Playfair Display", "Noto Serif SC", Georgia, serif;
                font-weight: 600; letter-spacing: -0.01em; line-height: 1.3;
                color: oklch(0.92 0.02 55); }
  h2 { margin-top: 0; font-size: 1.6em; padding-bottom: 8px; border-bottom: 2px solid oklch(0.70 0.16 45 / 0.4); }
  h3 { font-size: 1.25em; }
  h4 { font-size: 1.05em; }
  p, ul, ol, table, pre, .mermaid-rendered { margin: 12px 0; }
  a { color: oklch(0.70 0.16 45); }
  table { border-collapse: collapse; width: 100%; }
  th,td { border: 1px solid oklch(1 0 0 / 12%); padding: 8px 12px; font-size: 14px; }
  th { background: oklch(0.22 0.02 55); color: oklch(0.85 0.08 50); font-weight: 600; }
  pre { background: oklch(0.24 0.02 50); border: 1px solid oklch(1 0 0 / 12%); padding: 12px 16px; border-radius: 8px; overflow-x: auto; font-size: 13px; }
  code { background: oklch(0.24 0.02 50); padding: 1px 5px; border-radius: 4px; font-size: 0.9em; }
  mark.hl { background: oklch(0.60 0.12 78 / 0.35); padding: 0 3px; border-radius: 3px; }
  .narration { display: none !important; }
  .slide-hidden { opacity: 0 !important; }
  .anim { transition: opacity 350ms cubic-bezier(0.23, 1, 0.32, 1); }
  body.page-enter { animation: pageFade 420ms ease-out; }
  body.page-enter h2 { animation: titleUp 450ms ease-out; }
  .anim-enter-fade { animation: slideFade 420ms ease-out; }
  .anim-enter-up { animation: slideUp 450ms ease-out; }
  @keyframes pageFade { from { opacity: 0; } to { opacity: 1; } }
  @keyframes titleUp { from { opacity: 0; transform: translateY(14px); } to { opacity: 1; transform: none; } }
  @keyframes slideFade { from { opacity: 0; } to { opacity: 1; } }
  @keyframes slideUp { from { opacity: 0; transform: translateY(16px); } to { opacity: 1; transform: none; } }
  ::selection { background: oklch(0.60 0.12 78 / 0.35); }
  @media (prefers-reduced-motion: reduce) {
    body.page-enter,
    body.page-enter h2,
    .anim-enter-fade,
    .anim-enter-up { animation: none !important; }
    .anim { transition: opacity 150ms ease; }
  }
  .mermaid-rendered { display: flex; justify-content: center; overflow-x: auto; margin: 12px 0; }
  .mermaid-rendered svg { max-width: 100%; height: auto; }
  .mermaid-error { color: oklch(0.70 0.14 75); font-size: 13px; border: 1px dashed oklch(0.70 0.14 75 / 0.6); border-radius: 6px; padding: 8px 12px; }
  .row { display: flex; gap: 20px; }
  .row > div { flex: 1; }
  /* SVG 自适应: width=100% 固定 height 的 svg 会比例失真/溢出(LLM 常输出该组合);
     height:auto 让高度按 viewBox 等比推导, 内容不被横向压缩 */
  svg { max-width: 100%; height: auto; display: block; }
  /* 窄屏 .row 垂直堆叠: 双栏需各 ≥380px 才能完整显示固定宽 SVG(360px 级),
     低于 880px 容器双栏会被压缩(SVG 内容缩至 9-10px 文字, 用户反馈"内容挤在一起");
     640px 以下另减 body padding */
  @media (max-width: 880px) {
    .row { flex-direction: column; }
  }
  @media (max-width: 640px) {
    body { padding: 20px 24px; }
  }
`;

/**
 * 动画执行器(内联) — 原 public/slide-player.js。
 * 内联原因: 生产环境 Next standalone 的 public 静态服务对 .js/.png 等扩展名失效
 * (返回 SPA fallback HTML, 2026-08-06 线上验证 logo.png 亦受影响), 内联进 srcdoc 不依赖静态服务。
 * 安全: 本脚本是播放器框架提供的唯一 JS; LLM 生成的 HTML 经双层 sanitize 剥除所有 script 标签。
 */
const SLIDE_PLAYER_JS = `(function () {
  "use strict";
  // 页面级进入动画(确定性, 不依赖 LLM 是否给 data-anim)
  document.body.classList.add("page-enter");
  document.querySelectorAll("[data-anim]").forEach(function (sec) {
    var anim = sec.getAttribute("data-anim");
    if (anim === "fade-in") sec.classList.add("anim-enter-fade");
    else if (anim === "slide-up") sec.classList.add("anim-enter-up");
  });
  // 逐步揭示元素: LLM 给了 .anim 则用, 否则对主要内容块(p/li/表格行/图)做兜底分批
  var revealItems = Array.prototype.slice.call(document.querySelectorAll(".anim"));
  if (revealItems.length === 0) {
    revealItems = Array.prototype.slice.call(document.querySelectorAll("p, ul > li, table tbody > tr, .mermaid-rendered"))
      .filter(function (el) { return !el.closest(".narration"); });
    if (revealItems.length > 6) revealItems = revealItems.slice(0, 6);
  }
  var stepIndex = 0;
  revealItems.forEach(function (el) { el.classList.add("slide-hidden"); });
  function postState() {
    try {
      parent.postMessage({ type: "slide:state", revealCount: revealItems.length, stepIndex: stepIndex }, "*");
    } catch (e) {}
  }
  function stepForward() {
    if (stepIndex < revealItems.length) {
      revealItems[stepIndex].classList.remove("slide-hidden");
      stepIndex++;
    }
    postState();
  }
  function reset() {
    stepIndex = 0;
    revealItems.forEach(function (el) { el.classList.add("slide-hidden"); });
    postState();
  }
  window.addEventListener("message", function (e) {
    if (e.source !== parent) return; // 只接受父窗口消息(其他同源窗口无法冒充 parent)
    var d = e.data;
    if (!d || typeof d !== "object") return;
    if (d.type === "slide:step") stepForward();
    else if (d.type === "slide:reset") reset();
  });
  // 键盘转发: iframe 聚焦时按键不进父 window, 转发给父窗口统一处理(翻页/步进/全屏)
  document.addEventListener("keydown", function (e) {
    var k = e.key;
    if (["ArrowRight", "ArrowLeft", "PageDown", "PageUp", " ", "Spacebar", "f", "F", "Escape"].indexOf(k) >= 0) {
      e.preventDefault(); // 阻止 iframe 内默认滚动/焦点移动
      try { parent.postMessage({ type: "slide:keydown", key: k === "Spacebar" ? " " : k }, "*"); } catch (err) {}
    }
  });
  postState();
})();`;

function buildSrcdoc(html: string, isDark: boolean): string {
  // CSP 兜底: 禁网络/禁表单/禁弹窗; 内联脚本为播放器框架自身(sanitize 已剥除 LLM 输出中的 script)
  // script 必须放 body 末尾: 放 head 时同步执行早于 body 解析, querySelectorAll 取空 → 动画永不初始化
  return `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; connect-src 'none'; frame-ancestors 'self'; form-action 'none'">
<style>${isDark ? DARK_BODY_STYLE : LIGHT_BODY_STYLE}</style>
</head>
<body>
${html}
<script>${SLIDE_PLAYER_JS}</script>
</body>
</html>`;
}

/**
 * 单页渲染 — sandbox iframe(allow-scripts, 无 allow-same-origin)。
 * 即使 LLM 输出绕过清洗，恶意代码也运行在 opaque origin：无 cookie、无主站 DOM、无网络(connect-src 'none')。
 */
function SlidePageFrameBase({ html, stepSignal, resetSignal = 0, onFrameKeyDown, onStateChange }: SlidePageFrameProps) {
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const { resolvedTheme } = useTheme();
  const isDark = resolvedTheme === "dark";
  const onStateRef = useRef(onStateChange);
  onStateRef.current = onStateChange;
  const onKeyRef = useRef(onFrameKeyDown);
  onKeyRef.current = onFrameKeyDown;

  const srcdoc = useMemo(() => buildSrcdoc(html, isDark), [html, isDark]);

  // 监听 iframe 内上报的动画状态/键盘转发 — 校验来源: sandbox opaque origin 恒为 "null", source 必须是本 iframe
  useEffect(() => {
    const handler = (e: MessageEvent) => {
      if (e.source !== iframeRef.current?.contentWindow || e.origin !== "null") return;
      const d = e.data as { type?: string; revealCount?: number; stepIndex?: number; key?: string };
      if (d?.type === "slide:state") {
        onStateRef.current?.({ revealCount: d.revealCount ?? 0, stepIndex: d.stepIndex ?? 0 });
      } else if (d?.type === "slide:keydown" && typeof d.key === "string") {
        onKeyRef.current?.(d.key);
      }
    };
    window.addEventListener("message", handler);
    return () => window.removeEventListener("message", handler);
  }, []);

  // step 信号 → 转发给 iframe
  const prevSignal = useRef(stepSignal);
  useEffect(() => {
    if (stepSignal === prevSignal.current) return;
    prevSignal.current = stepSignal;
    iframeRef.current?.contentWindow?.postMessage({ type: "slide:step" }, "*");
  }, [stepSignal]);

  // reset 信号 → 转发给 iframe(重做本页后重置动画, 不揭示新页第一项)
  const prevReset = useRef(resetSignal);
  useEffect(() => {
    if (resetSignal === prevReset.current) return;
    prevReset.current = resetSignal;
    iframeRef.current?.contentWindow?.postMessage({ type: "slide:reset" }, "*");
  }, [resetSignal]);

  return (
    <iframe
      ref={iframeRef}
      title="演示文稿页面"
      sandbox="allow-scripts"
      srcDoc={srcdoc}
      className="h-full w-full border-0 bg-white dark:bg-[#111113]"
    />
  );
}

export const SlidePageFrame = memo(SlidePageFrameBase);
