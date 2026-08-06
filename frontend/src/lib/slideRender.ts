/**
 * 演示文稿 HTML 预渲染 — mermaid 图在主文档渲染成 SVG 后嵌入 srcdoc。
 *
 * 为什么在主文档渲染 mermaid：iframe 是 sandbox opaque origin，无法复用主文档的
 * mermaid bundle；且 mermaid 是重型依赖，不应打进 iframe srcdoc。
 * 这里动态 import（next/dynamic 风格），mermaid 只在首次遇到 mermaid 图时加载。
 */
import { sanitizeMermaid } from "@/components/MermaidDiagram";

let mermaidPromise: Promise<typeof import("mermaid")> | null = null;

function getMermaid() {
  if (!mermaidPromise) {
    mermaidPromise = import("mermaid");
  }
  return mermaidPromise;
}

/** 提取并渲染 <pre class="mermaid">…</pre> 块，替换为渲染后的 SVG 容器 */
export async function renderSlideMermaid(html: string): Promise<string> {
  if (!html.includes("mermaid")) return html;
  if (typeof document === "undefined") return html;

  const doc = new DOMParser().parseFromString(html, "text/html");
  const blocks = Array.from(doc.querySelectorAll("pre.mermaid"));
  if (blocks.length === 0) return html;

  // mermaid 类型声明不含动态模块 API, 这里收敛为 any 调用(与 MermaidDiagram 同款运行时代码)
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const mermaid = (await getMermaid()) as any;
  mermaid.initialize({
    startOnLoad: false,
    securityLevel: "strict",
    fontFamily: "inherit",
    theme: document.documentElement.classList.contains("dark") ? "dark" : "default",
  });

  for (const pre of blocks) {
    const raw = pre.textContent ?? "";
    if (!raw.trim()) {
      pre.replaceWith(createFallback("图表内容为空"));
      continue;
    }
    try {
      const cleaned = sanitizeMermaid(raw.trim());
      const id = `slide-mermaid-${Math.random().toString(36).slice(2, 10)}`;
      const { svg } = await mermaid.render(id, cleaned);
      document.getElementById(id)?.remove();
      const wrapper = doc.createElement("div");
      wrapper.className = "mermaid-rendered";
      wrapper.innerHTML = svg;
      pre.replaceWith(wrapper);
    } catch (err) {
      pre.replaceWith(createFallback(err instanceof Error ? err.message : "图表渲染失败"));
    }
  }
  return doc.body.innerHTML;
}

function createFallback(reason: string): HTMLElement {
  const div = document.createElement("div");
  div.className = "mermaid-error";
  div.textContent = `[图表渲染失败: ${reason}]`;
  return div;
}
