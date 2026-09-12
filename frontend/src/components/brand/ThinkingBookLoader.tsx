/**
 * 手绘风「思考的书」加载动效 — 品牌动效组件（方案 A · hand-drawn）
 *
 * 来源：brand/animations/anim-ai-generating-sketch.svg（设计稿），
 * 此处内联为 React 组件并把配色映射到主题变量：
 * - 墨线 → var(--foreground)（深色模式自动变纸色）
 * - 云朵泡底 → var(--card)
 * - 三点 → 赤陶 / 琥珀 / 青绿（呼应「读懂 / 记住 / 沉淀」三阶段）
 *
 * 纯 SVG + CSS 动画，无脚本、无外部资源。
 */
export function ThinkingBookLoader({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 220 170" role="img" aria-label="AI 生成中" className={className}>
      <style>{`
        .tb-dot{animation:tb-bounce 1.15s ease-in-out infinite}
        .tb-d2{animation-delay:.15s}.tb-d3{animation-delay:.3s}
        @keyframes tb-bounce{0%,100%{transform:translateY(0)}40%{transform:translateY(-7px)}}
        .tb-cloud{transform-box:fill-box;transform-origin:center;animation:tb-sway 3s ease-in-out infinite}
        @keyframes tb-sway{0%,100%{transform:rotate(-1.4deg)}50%{transform:rotate(1.4deg)}}
        .tb-tail{animation:tb-fade 1.15s ease-in-out infinite}.tb-t2{animation-delay:.15s}
        @keyframes tb-fade{0%,100%{opacity:.9}50%{opacity:.3}}
        .tb-shadow{transform-box:fill-box;transform-origin:center;animation:tb-press 1.15s ease-in-out infinite}
        @keyframes tb-press{0%,100%{opacity:.5;transform:scaleX(1)}40%{opacity:.32;transform:scaleX(.94)}}
        .tb-spark{animation:tb-twinkle 2.4s ease-in-out infinite}
        @keyframes tb-twinkle{0%,100%{opacity:.25}50%{opacity:1}}
      `}</style>
      <ellipse className="tb-shadow" cx="110" cy="132" rx="38" ry="5" fill="var(--muted)" />
      <g fill="none" stroke="var(--foreground)" strokeLinecap="round" strokeLinejoin="round">
        <path d="M110 78 C103 71 91 69 78 72 L77.5 95 C91 92 103 95 109.5 101" strokeWidth="3.5" />
        <path d="M110 78 C117 71 129 69 142 72 L142.5 95 C129 92 117 95 110.5 101" strokeWidth="3.5" />
        <path d="M74 100 C88 109 102 110 110 105 C118 110 132 109 146 100" strokeWidth="3" />
        <path d="M88 80 C95 79 101 79.5 106 81" stroke="var(--primary)" strokeWidth="2.5" />
      </g>
      <circle className="tb-tail" cx="104" cy="52" r="3" fill="none" stroke="var(--foreground)" strokeWidth="2.2" />
      <circle className="tb-tail tb-t2" cx="109" cy="60" r="2" fill="none" stroke="var(--foreground)" strokeWidth="2" />
      <g className="tb-cloud">
        <path
          d="M93 33 C91 25 97 17 105 17 C107 11 118 10 121 15 C128 14 132 21 128 26 C133 31 127 38 120 37 C116 42 105 43 101 37 C95 39 90 37 93 33 Z"
          fill="var(--card)" stroke="var(--foreground)" strokeWidth="3" strokeLinejoin="round"
        />
        <circle className="tb-dot" cx="101" cy="27" r="4.6" fill="var(--primary)" />
        <circle className="tb-dot tb-d2" cx="110" cy="27.5" r="4.6" fill="var(--accent-amber, #C99244)" />
        <circle className="tb-dot tb-d3" cx="119" cy="27" r="4.6" fill="var(--accent-teal, #2F8C7F)" />
      </g>
      <path
        className="tb-spark"
        d="M152 44 C152.6 48.5 153.5 49.4 158 50 C153.5 50.6 152.6 51.5 152 56 C151.4 51.5 150.5 50.6 146 50 C150.5 49.4 151.4 48.5 152 44 Z"
        fill="var(--accent-amber, #C99244)"
      />
    </svg>
  );
}
