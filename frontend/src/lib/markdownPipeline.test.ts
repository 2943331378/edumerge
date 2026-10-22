import { describe, it, expect } from "vitest";
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative, sep } from "node:path";

/**
 * 公式渲染管线门禁（2026-10 事故：笔记阅读态换成裸 ReactMarkdown，
 * `$...$` 原样显示且 `\,` 被 CommonMark 当转义吃掉，看起来像"公式格式错了"）。
 *
 * 这个 bug 反复出现的原因是"新增渲染入口时忘记挂 remark-math"——
 * 单测只能证明改过的那条路径对，所以这里直接扫源码做静态约束：
 *   1. 用 <ReactMarkdown> 的文件，remarkPlugins 必须带 remarkMath；
 *   2. 用了 remarkMath 就必须搭 rehypeKatex，否则公式不渲染；
 *   3. 不允许再出现「只有 remarkGfm」的 Markdown 渲染点。
 * 纯源码 diff、原文切片等刻意不做公式渲染的场景请用别的组件，不要放开规则。
 */
const SRC_ROOT = join(process.cwd(), "src");
const MATH_MARKDOWN = "components/MathMarkdown.tsx";

function walk(dir: string): string[] {
  const out: string[] = [];
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    if (statSync(full).isDirectory()) out.push(...walk(full));
    else if (/\.(tsx?|mts)$/.test(entry) && !/\.test\.(tsx?|mts)$/.test(entry)) out.push(full);
  }
  return out;
}

const files = walk(SRC_ROOT).map((full) => ({
  path: relative(SRC_ROOT, full).split(sep).join("/"),
  code: readFileSync(full, "utf8"),
}));

describe("Markdown 公式渲染管线（静态门禁）", () => {
  it("所有 <ReactMarkdown> 调用点都挂了 remarkMath + rehypeKatex", () => {
    const offenders: string[] = [];
    for (const { path, code } of files) {
      if (!code.includes("<ReactMarkdown")) continue;
      const pluginBlocks = [...code.matchAll(/remarkPlugins=\{(\[[^\]]*\])\}/g)].map((m) => m[1]);
      const hasRemarkMath = pluginBlocks.length > 0 && pluginBlocks.every((b) => b.includes("remarkMath"));
      const hasKatex = code.includes("rehypeKatex");
      if (!hasRemarkMath || !hasKatex) {
        offenders.push(`${path} (remarkMath=${hasRemarkMath ? "ok" : "missing"}, rehypeKatex=${hasKatex ? "ok" : "missing"})`);
      }
    }
    expect(offenders, `未接入公式管线的 Markdown 渲染点：\n${offenders.join("\n")}`).toEqual([]);
  });

  it("不允许出现「只有 remarkGfm」的 Markdown 渲染点", () => {
    const offenders = files
      .filter(({ code }) => /remarkPlugins=\{\[remarkGfm\]\}/.test(code))
      .map(({ path }) => path);
    expect(offenders, `裸 remarkGfm 渲染点：\n${offenders.join("\n")}`).toEqual([]);
  });

  it("MathMarkdown 自身必须同时启用 remarkMath、rehypeKatex 与定界符归一化", () => {
    const wrapper = files.find(({ path }) => path === MATH_MARKDOWN);
    expect(wrapper, "找不到 components/MathMarkdown.tsx").toBeTruthy();
    expect(wrapper!.code).toContain("remarkMath");
    expect(wrapper!.code).toContain("rehypeKatex");
    expect(wrapper!.code).toContain("preprocessLatex");
    expect(wrapper!.code).toContain("rehypeHighlight");
    expect(wrapper!.code).toContain("rehypeSanitize");
  });

  it("直接 <ReactMarkdown> 仅允许存在于 MathMarkdown 管线内（审计 F2-010 统一管线）", () => {
    const offenders = files
      .filter(({ path, code }) => path !== MATH_MARKDOWN && code.includes("<ReactMarkdown"))
      .map(({ path }) => path);
    expect(offenders, `绕过 MathMarkdown 管线直接渲染 Markdown：\n${offenders.join("\n")}`).toEqual([]);
  });
});
