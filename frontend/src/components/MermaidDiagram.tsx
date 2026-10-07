"use client";

import { useEffect, useRef, useState } from "react";
import { useTheme } from "next-themes";
import mermaid from "mermaid";
import { AlertTriangle, Loader2 } from "lucide-react";
import { cn } from "@/lib/utils";

let currentTheme: string | null = null;

const CLOSE: Record<string, string> = { '[': ']', '{': '}', '(': ')' };

/** 匹配节点 ID：英文+数字+下划线+CJK+日文假名+韩文 */
const ID_CHAR = /[\w一-鿿぀-ゟ゠-ヿ가-힯]/;

/** 修复 LLM 生成的 mermaid 中常见的语法错误 */
export function sanitizeMermaid(raw: string): string {
  // ── 0. 全角括号 → 半角 ──
  let code = raw.replace(/（/g, '(').replace(/）/g, ')');

  // ── 0.5 中文节点 ID → 拼音/英文短 ID ──
  // Mermaid 不支持非 ASCII 节点 ID，将中文 ID 替换为 node_N
  const idMap = new Map<string, string>();
  let idCounter = 0;
  code = code.replace(/^(\s*)([A-Za-z_][\w]*)(\s*\[)/gm, (match, prefix, id, bracket) => {
    // 这个是正常英文 ID，保留
    return match;
  });
  // 替换行首的中文节点 ID: 如 "概念A[" → "node_0["
  code = code.replace(/(^|\n\s*)([一-鿿぀-ゟ゠-ヿ가-힯][\w一-鿿぀-ゟ゠-ヿ가-힯]*)(\s*[\[\{\(])/gm, (_m, prefix, id, bracket) => {
    if (!idMap.has(id)) idMap.set(id, `node_${idCounter++}`);
    return prefix + idMap.get(id) + bracket;
  });
  // 替换边引用中的中文 ID: 如 "概念A --> 概念B"
  if (idMap.size > 0) {
    for (const [cn, en] of idMap) {
      code = code.replace(new RegExp(cn.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'g'), en);
    }
  }

  // ── 1. 节点文本: 逐字符匹配，正确处理嵌套括号 ──
  const chars = [...code];
  const parts: string[] = [];
  let i = 0;
  while (i < chars.length) {
    if (ID_CHAR.test(chars[i])) {
      let id = '';
      while (i < chars.length && ID_CHAR.test(chars[i])) { id += chars[i]; i++; }
      if (i < chars.length && (chars[i] === '[' || chars[i] === '{' || chars[i] === '(')) {
        const open = chars[i];
        const expectedClose = CLOSE[open];
        i++;
        let inner = '';
        let depth = 1;
        while (i < chars.length && depth > 0) {
          if (chars[i] === expectedClose) { depth--; if (depth === 0) break; }
          if (chars[i] === open) depth++;
          inner += chars[i]; i++;
        }
        if (i < chars.length) i++;
        const trimmed = inner.trim();
        if (trimmed.startsWith('"') && trimmed.endsWith('"')) {
          parts.push(id + open + inner + expectedClose);
        } else if (/[{},:;()|]/.test(trimmed)) {
          parts.push(id + open + '"' + trimmed.replace(/"/g, '#quot;').replace(/\|/g, '#124;') + '"' + expectedClose);
        } else {
          parts.push(id + open + inner + expectedClose);
        }
      } else {
        parts.push(id);
      }
    } else {
      parts.push(chars[i]);
      i++;
    }
  }
  code = parts.join('');

  // ── 2. subgraph 标题: 去除括号等特殊字符 ──
  code = code.replace(/^(\s*subgraph\s+)(.+)$/gim, (_m, prefix: string, title: string) => {
    return prefix + title.replace(/[(){}[\]]/g, '');
  });

  // ── 3. 边标签: 剥离引号，转义方括号、尖括号、括号 ──
  code = code.replace(/\|([^|]*)\|/g, (_m, inner: string) => {
    let t = inner.replace(/"/g, '');
    t = t.replace(/[[\]]/g, (c: string) => (c === '[' ? '#91;' : '#93;'));
    t = t.replace(/[<>]/g, (c: string) => (c === '<' ? '#lt;' : '#gt;'));
    t = t.replace(/[()]/g, (c: string) => (c === '(' ? '&lpar;' : '&rpar;'));
    return '|' + t + '|';
  });

  // ── 4. 注释行清理尖括号 ──
  code = code.replace(/^(\s*%%.*)$/gm, (line) => line.replace(/[<>]/g, ''));

  // ── 5. 确保图表声明在首行（LLM 有时在前面加空行或文字） ──
  const lines = code.split('\n');
  const firstDiagramLine = lines.findIndex((l) =>
    /^\s*(graph|flowchart|sequenceDiagram|classDiagram|stateDiagram|gantt|pie|erDiagram|journey|mindmap|block-beta|sankey-beta|timeline|xychart-beta|radar-beta)/i.test(l)
  );
  if (firstDiagramLine > 0) {
    // 检查前面的行是否都是空行或注释
    const before = lines.slice(0, firstDiagramLine);
    if (before.every((l) => l.trim() === '' || l.trim().startsWith('%%'))) {
      code = lines.slice(firstDiagramLine).join('\n');
    }
  }

  // ── 6. sequenceDiagram: 消息/Note 文本里的半角分号 ; → 全角 ； ──
  // mermaid 11.x 的 sequenceDiagram 词法器会把消息/Note 文本里的半角分号当作语句
  // 终止符, 导致 "Syntax error in text". 实测双引号/单引号均无法保护, HTML 实体
  // (&lt;/&gt;) 反而触发新错误, 唯一可行方案是替换成全角分号. sequenceDiagram 语法
  // 本身不使用半角分号, 故整块替换安全.
  if (/^\s*sequenceDiagram\b/im.test(code)) {
    code = code.replace(/;/g, '；');
  }

  return code;
}

function syncMermaidTheme() {
  const isDark = document.documentElement.classList.contains("dark");
  const theme = isDark ? "dark" : "default";
  if (theme === currentTheme) return;
  currentTheme = theme;
  mermaid.initialize({
    startOnLoad: false,
    theme,
    securityLevel: "strict",
    fontFamily: "inherit",
    flowchart: { curve: "basis", padding: 15 },
  });
}

interface Props {
  code: string;
}

export function MermaidDiagram({ code }: Props) {
  const containerRef = useRef<HTMLDivElement>(null);
  const [error, setError] = useState<string | null>(null);
  const [rendering, setRendering] = useState(true);
  const { resolvedTheme } = useTheme();

  useEffect(() => {
    if (!containerRef.current || !code.trim()) return;
    syncMermaidTheme();
    setRendering(true);

    let cancelled = false;
    const render = async () => {
      try {
        const id = `mermaid-${Math.random().toString(36).slice(2, 10)}`;
        const cleaned = sanitizeMermaid(code.trim());
        const { svg } = await mermaid.render(id, cleaned);
        document.getElementById(id)?.remove();
        if (!cancelled && containerRef.current) {
          containerRef.current.innerHTML = svg;
          setError(null);
        }
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : "图表渲染失败");
        }
      } finally {
        if (!cancelled) setRendering(false);
      }
    };
    void render();
    return () => { cancelled = true; };
    // 主题切换（dark/light）时重渲 — mermaid 主题色是初始化期注入的
  }, [code, resolvedTheme]);

  if (error) {
    return (
      <div className="my-4 rounded-lg border border-amber-200 bg-amber-50 dark:border-amber-800 dark:bg-amber-950/30">
        <div className="flex items-center gap-2 px-3 py-2 text-xs text-amber-700 dark:text-amber-400">
          <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
          <span>图表渲染失败</span>
        </div>
        <details className="px-3 pb-2">
          <summary className="cursor-pointer text-[11px] text-amber-600/60 dark:text-amber-400/60">查看源码</summary>
          <pre className="mt-1 max-h-32 overflow-auto rounded bg-amber-100/50 dark:bg-amber-900/20 p-2 text-[11px] text-amber-800/80 dark:text-amber-300/70 whitespace-pre-wrap font-mono">{code.trim()}</pre>
        </details>
      </div>
    );
  }

  return (
    <div className="relative my-4">
      {/* mermaid 写入目标：React 永不管理此容器的子节点，innerHTML 替换才安全 */}
      <div
        ref={containerRef}
        className={cn(
          "flex justify-center overflow-x-auto rounded-lg border border-border/30 bg-background/50 px-4 py-3 [&>svg]:max-w-full [&>svg]:h-auto",
          rendering && "min-h-[80px]",
        )}
      />
      {/* 异步渲染占位 — 必须在写入目标之外：innerHTML 会摧毁容器内全部子节点，
          若占位是 React 管理的子节点，渲染完成 removeChild 即抛 DOMException */}
      {rendering && (
        <div className="absolute inset-0 flex items-center justify-center" aria-hidden="true">
          <Loader2 className="h-4 w-4 animate-spin text-muted-foreground/50" />
        </div>
      )}
    </div>
  );
}
