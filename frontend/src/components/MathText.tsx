"use client";

import { memo, useMemo } from "react";
import katex from "katex";

type Segment = string | { html: string };

/**
 * 按 $...$ / $$...$$ / \(...\) / \[...\] 把文本切成纯文本段与公式段。
 * `$$` 与 `\[` 分支在前，避免被单 `$` 分支吃掉一半定界符；
 * 行内 `$` 不跨行，防止两个独立 "$" 之间的大段文本被误判为公式。
 */
function renderSegments(text: string): Segment[] {
  const segments: Segment[] = [];
  const re = /\$\$([^$]+?)\$\$|\$([^$\n]+?)\$|\\\(([\s\S]+?)\\\)|\\\[([\s\S]+?)\\\]/g;
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text))) {
    if (m.index > last) segments.push(text.slice(last, m.index));
    const tex = (m[1] ?? m[2] ?? m[3] ?? m[4] ?? "").trim();
    const displayMode = m[1] != null || m[4] != null;
    try {
      segments.push({ html: katex.renderToString(tex, { displayMode, throwOnError: false }) });
    } catch {
      segments.push(m[0]); // KaTeX parser 拒绝的极端输入回退原文
    }
    last = m.index + m[0].length;
  }
  if (last < text.length) segments.push(text.slice(last));
  return segments;
}

interface MathTextProps {
  text: string | undefined | null;
  className?: string;
}

/**
 * 短文本行内公式渲染 — 题目、选项、解析、闪卡正反面等纯文本场景
 * （完整 Markdown 内容请用 MathMarkdown）。
 *
 * 纯文本段走 React 文本节点（自动转义）；公式段为 katex.renderToString 输出
 * （默认 trust: false，自身已安全转义），两者均无 XSS 面。
 * 公式渲染失败时 KaTeX 输出红色错误文本（throwOnError: false），便于发现生成质量问题。
 */
export const MathText = memo(function MathText({ text, className }: MathTextProps) {
  const segments = useMemo(() => renderSegments(text ?? ""), [text]);
  return (
    <span className={className}>
      {segments.map((seg, i) =>
        typeof seg === "string" ? (
          <span key={i}>{seg}</span>
        ) : (
          <span key={i} dangerouslySetInnerHTML={{ __html: seg.html }} />
        ),
      )}
    </span>
  );
});
