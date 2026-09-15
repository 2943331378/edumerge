import { render } from "@testing-library/react";
import { describe, it, expect } from "vitest";
import { MathText } from "./MathText";

// 注意：JSX 字符串属性不处理反斜杠转义，含 LaTeX 的输入一律用 {..} JS 字符串表达式
describe("MathText", () => {
  it("renders $ inline math as KaTeX", () => {
    const { container } = render(<MathText text={"求解 $x^2+1=0$ 的根"} />);
    expect(container.querySelector(".katex")).not.toBeNull();
    expect(container.textContent).toContain("求解");
    expect(container.textContent).toContain("的根");
  });

  it("renders \\( \\) delimiters", () => {
    const { container } = render(<MathText text={"区间 \\([0,1]\\) 内"} />);
    expect(container.querySelector(".katex")).not.toBeNull();
    expect(container.textContent).toContain("区间");
  });

  it("renders $$ math in display mode", () => {
    const { container } = render(<MathText text={"定义 $$\\int_a^b f(x)\\,dx$$ 如下"} />);
    expect(container.querySelector(".katex-display")).not.toBeNull();
  });

  it("keeps plain text untouched when no delimiters present", () => {
    const { container } = render(<MathText text="普通题目文本，没有公式" />);
    expect(container.querySelector(".katex")).toBeNull();
    expect(container.textContent).toBe("普通题目文本，没有公式");
  });

  it("renders KaTeX error span for invalid LaTeX instead of throwing", () => {
    const { container } = render(<MathText text={"坏公式 $\\foo{$ 测试"} />);
    expect(container.querySelector(".katex-error")).not.toBeNull();
  });

  it("does not treat a single dollar sign as a delimiter", () => {
    const { container } = render(<MathText text="价格 $5 左右" />);
    expect(container.querySelector(".katex")).toBeNull();
    expect(container.textContent).toBe("价格 $5 左右");
  });

  it("handles undefined / null text safely", () => {
    const { container } = render(<MathText text={undefined} />);
    expect(container.textContent).toBe("");
  });
});
