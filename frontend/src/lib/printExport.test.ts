import { describe, it, expect } from "vitest";
import { markdownToPrintHtml } from "./printExport";

/**
 * 打印/导出 PDF 是笔记页的二级渲染路径（隐藏 iframe 自带 HTML），
 * 之前直接把 Markdown 当纯文本转义，`$...$` 会原样打印且 `\,` 被吃掉。
 */
describe("markdownToPrintHtml 公式渲染", () => {
  it("行内公式渲染为 KaTeX，且不残留定界符或丢空格的反斜杠", () => {
    const html = markdownToPrintHtml("定积分 $\\int_a^b f(x)\\,dx$ 是一个实数");
    expect(html).toContain('class="katex"');
    expect(html).not.toContain("$");
    expect(html).not.toContain("f(x),dx");
  });

  it("独立公式渲染为 display 模式块", () => {
    const html = markdownToPrintHtml("变限积分：\n\n$$\\Phi(x)=\\int_a^x f(t)\\,dt$$\n\n如上");
    expect(html).toContain("katex-display");
    expect(html).not.toContain("$$");
  });

  it("代码围栏内的美元符不会被当成公式", () => {
    const html = markdownToPrintHtml("示例：\n\n```bash\necho $HOME $PATH\n```\n\n结束");
    expect(html).not.toContain("katex");
    expect(html).toContain("$HOME $PATH");
  });

  it("保留标题、加粗与列表结构（此前被 <br> 转换提前打断）", () => {
    const html = markdownToPrintHtml("## 核心概念\n\n**要点**如下：\n\n- 第一条\n- 第二条\n\n1. 步骤一");
    expect(html).toContain("<h2>核心概念</h2>");
    expect(html).toContain("<strong>要点</strong>");
    expect(html).toContain("<ul>");
    expect(html).toContain("<li>第一条</li>");
    expect(html).toContain("<ol>");
    expect(html).toContain("<li>步骤一</li>");
  });

  it("转义原始 HTML，避免导出文档执行注入脚本", () => {
    const html = markdownToPrintHtml("正文 <img src=x onerror=alert(1)> 结束");
    expect(html).not.toContain("<img");
    expect(html).toContain("&lt;img");
  });
});
