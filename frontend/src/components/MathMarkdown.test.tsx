import { render } from "@testing-library/react";
import { describe, it, expect } from "vitest";
import { MathMarkdown } from "./MathMarkdown";

describe("MathMarkdown", () => {
  it("renders inline $ math as KaTeX", () => {
    const { container } = render(
      <MathMarkdown>{"分割区间 $a=x_0<x_1<\\cdots<x_n=b$ 完成划分"}</MathMarkdown>,
    );
    expect(container.querySelector(".katex")).not.toBeNull();
  });

  it("renders display $$ math as KaTeX display block", () => {
    const { container } = render(
      <MathMarkdown>{"$$\\int_a^b f(x)\\,dx=\\lim_{\\lambda\\to 0}\\sum_{i=1}^n f(\\xi_i)\\Delta x_i$$"}</MathMarkdown>,
    );
    expect(container.querySelector(".katex-display")).not.toBeNull();
  });

  it("converts \\( \\) inline delimiters to KaTeX", () => {
    const { container } = render(
      <MathMarkdown>{"任取 \\(\\xi_i\\in[x_{i-1},x_i]\\) 即可"}</MathMarkdown>,
    );
    expect(container.querySelector(".katex")).not.toBeNull();
  });

  it("converts \\[ \\] block delimiters to KaTeX display", () => {
    const { container } = render(
      <MathMarkdown>{"如下\n\n\\[\nE=mc^2\n\\]\n\n完毕"}</MathMarkdown>,
    );
    expect(container.querySelector(".katex-display")).not.toBeNull();
  });

  it("does not transform delimiters inside fenced code blocks", () => {
    const { container } = render(
      <MathMarkdown>{"```\nint[] arr = new int[10];\narr[\\(i\\)] = \\[x\\];\n```"}</MathMarkdown>,
    );
    expect(container.querySelector(".katex")).toBeNull();
    expect(container.textContent).toContain("arr[\\(i\\)]");
    expect(container.textContent).toContain("\\[x\\]");
  });

  it("renders math when sanitize mode is on", () => {
    const { container } = render(
      <MathMarkdown sanitize>{"黎曼和 $S_n=\\sum_{i=1}^n f(\\xi_i)\\Delta x_i$ 收敛"}</MathMarkdown>,
    );
    expect(container.querySelector(".katex")).not.toBeNull();
  });

  it("promotes single-line $$ block glued to text into display math", () => {
    const content = "取极限：若极限存在则定义为定积分\n$$\\int_a^b f(x)\\,dx=\\lim_{\\lambda\\to 0}\\sum_{i=1}^n f(\\xi_i)\\Delta x_i$$";
    const { container } = render(<MathMarkdown sanitize>{content}</MathMarkdown>);
    expect(container.querySelector(".katex-display")).not.toBeNull();
  });

  it("renders full Riemann note section without leaking raw $ delimiters", () => {
    const content = [
      "运作机制（四步法）：",
      "分割：$a=x_0<x_1<\\cdots<x_n=b$，$\\Delta x_i=x_i-x_{i-1}$",
      "求和：黎曼和 $S_n=\\sum_{i=1}^n f(\\xi_i)\\Delta x_i$",
      "$$\\int_a^b f(x)\\,dx=\\lim_{\\lambda\\to 0}\\sum_{i=1}^n f(\\xi_i)\\Delta x_i$$",
    ].join("\n");
    const { container } = render(<MathMarkdown sanitize>{content}</MathMarkdown>);
    expect(container.querySelector(".katex")).not.toBeNull();
    expect(container.querySelector(".katex-display")).not.toBeNull();
    // 定界符被 KaTeX 消费，不再以原始 $ 形式出现在渲染结果中
    expect(container.textContent).not.toContain("$");
  });
});
