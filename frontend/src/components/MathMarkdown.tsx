"use client";

import ReactMarkdown, { type Components } from "react-markdown";
import remarkGfm from "remark-gfm";
import remarkMath from "remark-math";
import rehypeSanitize, { defaultSchema } from "rehype-sanitize";
import rehypeKatex from "rehype-katex";
import rehypeHighlight from "rehype-highlight";
import type { PluggableList } from "unified";
import { preprocessLatex } from "@/lib/latex";

/**
 * 公共 sanitize schema：在默认基础上放行 code 的 className。
 * remark-math 产出的公式节点形如 <code class="language-math math-inline">，
 * rehype-katex 依赖 language-math 类名检测；Mermaid 的 language-mermaid 同理。
 */
export const mathSanitizeSchema = {
  ...defaultSchema,
  attributes: {
    ...defaultSchema.attributes,
    code: [...(defaultSchema.attributes?.code ?? []), "className"],
  },
};

interface MathMarkdownProps {
  children: string;
  /** 渲染 AI 生成的富文本时开启 — rehype-sanitize 在 rehype-katex 之前执行，
   *  先清洗原始 HTML 防 XSS，KaTeX 输出（自身已安全转义）不再被清洗 */
  sanitize?: boolean;
  /** 代码块语法高亮（rehype-highlight）— 聊天/含代码内容开启（审计 F2-010 统一管线） */
  highlight?: boolean;
  components?: Components;
  className?: string;
}

/**
 * 带 KaTeX 公式渲染的公共 Markdown 组件 — 全站 AI 内容统一管线（审计 F2-010）。
 * 插件顺序固定：sanitize → highlight → katex。
 */
export function MathMarkdown({ children, sanitize = false, highlight = false, components, className }: MathMarkdownProps) {
  const rehypePlugins: PluggableList = [
    ...(sanitize ? ([[rehypeSanitize, mathSanitizeSchema]] as PluggableList) : []),
    ...(highlight ? [rehypeHighlight] : []),
    rehypeKatex,
  ];

  const md = (
    <ReactMarkdown
      remarkPlugins={[remarkGfm, remarkMath]}
      rehypePlugins={rehypePlugins}
      components={components}
    >
      {preprocessLatex(children)}
    </ReactMarkdown>
  );

  // react-markdown v10 移除了 className prop，需要时用外层 wrapper 承载
  return className ? <div className={className}>{md}</div> : md;
}
