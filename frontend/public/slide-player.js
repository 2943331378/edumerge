/**
 * 演示文稿播放器动画执行器 — 运行于 sandbox iframe 内（opaque origin）。
 *
 * 职责：
 * - 收集 .anim 元素，初始隐藏，收到 step 信号逐个揭示
 * - 页面级 data-anim 进入动画（fade-in / slide-up）
 * - 通过 postMessage 向父窗口上报揭示状态
 *
 * 安全：本文件是播放器框架提供的唯一 JS（LLM 生成的 HTML 禁止含 script），
 * 见 EDUMERGE-TECH-IMPLEMENTATION-PLAN D3。
 */
(function () {
  "use strict";
  var revealItems = Array.prototype.slice.call(document.querySelectorAll(".anim"));
  var stepIndex = 0;

  // 初始隐藏需要逐步揭示的元素
  revealItems.forEach(function (el) {
    el.classList.add("slide-hidden");
  });

  // 页面级进入动画
  document.querySelectorAll("[data-anim]").forEach(function (sec) {
    var anim = sec.getAttribute("data-anim");
    if (anim === "fade-in") sec.classList.add("anim-enter-fade");
    else if (anim === "slide-up") sec.classList.add("anim-enter-up");
  });

  function postState() {
    try {
      parent.postMessage(
        { type: "slide:state", revealCount: revealItems.length, stepIndex: stepIndex },
        "*"
      );
    } catch (e) {
      /* sandbox 下忽略 */
    }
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
    revealItems.forEach(function (el) {
      el.classList.add("slide-hidden");
    });
    postState();
  }

  window.addEventListener("message", function (e) {
    var d = e.data;
    if (!d || typeof d !== "object") return;
    if (d.type === "slide:step") stepForward();
    else if (d.type === "slide:reset") reset();
  });

  // 就绪上报
  postState();
})();
