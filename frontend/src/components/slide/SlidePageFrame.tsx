"use client";

import { memo, useEffect, useMemo, useRef, useState } from "react";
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

const LIGHT_BODY_STYLE = `
  * { box-sizing: border-box; }
  html, body { height: 100%; }
  body { font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif;
         margin: 0; padding: 28px 40px; line-height: 1.7; color: #1f2328;
         overflow-y: auto; -webkit-font-smoothing: antialiased; }
  h1,h2,h3,h4 { line-height: 1.35; }
  h2 { margin-top: 0; font-size: 1.55em; }
  p, ul, ol, table, pre, .mermaid-rendered { margin: 10px 0; }
  a { color: #b3401f; }
  table { border-collapse: collapse; width: 100%; }
  td,th { border: 1px solid #d0d7de; padding: 6px 10px; font-size: 14px; }
  pre { background: #f6f8fa; padding: 10px 14px; border-radius: 8px; overflow-x: auto; font-size: 13px; }
  code { background: #f6f8fa; padding: 1px 5px; border-radius: 4px; font-size: 0.9em; }
  mark.hl { background: #ffe08a; padding: 0 3px; border-radius: 3px; }
  /* 旁白(讲解稿)不参与页面展示 */
  .narration { display: none !important; }
  /* 动画: 逐步揭示 */
  .slide-hidden { opacity: 0 !important; }
  .anim { transition: opacity .45s ease; }
  /* 动画: 页面级进入(播放器自动附加, 不依赖 LLM) */
  body.page-enter { animation: pageFade .5s ease; }
  body.page-enter h2 { animation: titleUp .55s ease; }
  .anim-enter-fade { animation: slideFade .55s ease; }
  .anim-enter-up { animation: slideUp .55s ease; }
  @keyframes pageFade { from { opacity: 0; } to { opacity: 1; } }
  @keyframes titleUp { from { opacity: 0; transform: translateY(14px); } to { opacity: 1; transform: none; } }
  @keyframes slideFade { from { opacity: 0; } to { opacity: 1; } }
  @keyframes slideUp { from { opacity: 0; transform: translateY(16px); } to { opacity: 1; transform: none; } }
  .mermaid-rendered { display: flex; justify-content: center; overflow-x: auto; margin: 12px 0; }
  .mermaid-rendered svg { max-width: 100%; height: auto; }
  .mermaid-error { color: #b45309; font-size: 13px; border: 1px dashed #f59e0b; border-radius: 6px; padding: 8px 12px; }
  .row { display: flex; gap: 20px; }
  .row > div { flex: 1; }
`;

const DARK_BODY_STYLE = LIGHT_BODY_STYLE.replace(
  "color: #1f2328;",
  "color: #e6e6e6; background: #111113;"
)
  .replace("border: 1px solid #d0d7de;", "border: 1px solid #3f3f46;")
  .replace("background: #f6f8fa;", "background: #27272a;")
  .replace("background: #ffe08a;", "background: #92600a; color: #fde68a;")
  .replace("color: #b3401f;", "color: #f09068;");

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
  return `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; connect-src 'none'; frame-ancestors 'self'; form-action 'none'">
<style>${isDark ? DARK_BODY_STYLE : LIGHT_BODY_STYLE}</style>
<script>${SLIDE_PLAYER_JS}</script>
</head>
<body>
${html}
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
