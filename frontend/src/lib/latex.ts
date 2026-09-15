/**
 * LaTeX 定界符预处理 — 把 LLM 常见的 \( \) \[ \] 分隔符统一转为
 * remark-math 支持的 $ / $$，供所有 KaTeX 渲染管线共用。
 *
 * 代码段（``` / ~~~ 围栏块、行内反引号）先摘出占位，避免代码示例中的
 * \[ \]（数组下标、shell 转义演示等）被误改成公式定界符。
 * 围栏块未闭合（流式渲染进行中）时 stash 到字符串结尾，还原后由
 * remark 按未闭合代码块正常处理。
 */
export function preprocessLatex(text: string): string {
  if (!text || !text.includes("\\")) return text;

  const store: string[] = [];
  const stash = (m: string) => `\u0000${store.push(m) - 1}\u0000`;

  let out = text.replace(/```[\s\S]*?(?:```|$)|~~~[\s\S]*?(?:~~~|$)/g, stash);
  out = out.replace(/`[^`\n]+`/g, stash);

  out = out.replace(/\\\[([\s\S]*?)\\\]/g, (_, p1: string) => `$$\n${p1}\n$$`);
  out = out.replace(/\\\((.+?)\\\)/g, (_, p1: string) => `$${p1}$`);

  // 单行 $$...$$（LLM 常紧贴文本输出）→ 展开为标准三行结构。
  // remark-math 的 flow math 要求闭合 $$ 独占一行，单行写法会被降级为行内公式。
  out = out.replace(/(^|\n)[ \t]*\$\$(.+?)\$\$[ \t]*(?=\n|$)/g, (_, pre: string, body: string) => `${pre}\n\n$$\n${body.trim()}\n$$\n\n`);
  // 多行 $$ 块的前后补空行，避免与段落文本黏连。
  // 注意：replacement 必须用函数形式 — 字符串里的 "$$" 会被 replace 解释为字面 "$"。
  out = out.replace(/([^\n]\n)[ \t]*\$\$[ \t]*(?=\n)/g, (_, p1: string) => `${p1}\n$$\n`);
  out = out.replace(/\n[ \t]*\$\$[ \t]*\n(?=[^\n])/g, () => "\n$$\n\n");

  return out.replace(/\u0000(\d+)\u0000/g, (_, i: string) => store[Number(i)]);
}
