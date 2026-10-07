import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, waitFor } from "@testing-library/react";
import { MermaidDiagram } from "./MermaidDiagram";

const mermaidRender = vi.hoisted(() => vi.fn());

vi.mock("mermaid", () => ({
  default: {
    initialize: vi.fn(),
    render: mermaidRender,
  },
}));

vi.mock("next-themes", () => ({
  useTheme: () => ({ resolvedTheme: "light" }),
}));

/**
 * removeChild 回归：mermaid 通过 innerHTML 注入 SVG，会摧毁容器内既有子节点。
 * 若 React 管理的 loading 占位与 innerHTML 写入目标同容器，
 * 渲染完成提交时 removeChild 抛 DOMException（生产曾出现）。
 * 不变量：写入目标容器内的子节点只能来自 innerHTML。
 */
describe("MermaidDiagram", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mermaidRender.mockResolvedValue({ svg: '<svg data-testid="mermaid-svg"></svg>' });
  });

  it("渲染完成注入 SVG、spinner 退出，不抛 removeChild", async () => {
    const view = render(<MermaidDiagram code={"graph TD\nA-->B"} />);

    expect(document.querySelector(".animate-spin")).toBeTruthy();
    await waitFor(() => {
      expect(document.querySelector('[data-testid="mermaid-svg"]')).toBeTruthy();
    });
    await waitFor(() => {
      expect(document.querySelector(".animate-spin")).toBeNull();
    });

    // 不变量：SVG 容器内只有 mermaid 写入的内容，React 子节点（spinner）绝不在其中
    const svg = document.querySelector('[data-testid="mermaid-svg"]');
    expect(svg?.parentElement?.childElementCount).toBe(1);

    expect(() => view.unmount()).not.toThrow();
  });

  it("代码变化触发重渲，容器整体替换不累积不崩溃", async () => {
    const view = render(<MermaidDiagram code={"graph TD\nA-->B"} />);
    await waitFor(() => expect(mermaidRender).toHaveBeenCalledTimes(1));

    view.rerender(<MermaidDiagram code={"graph TD\nB-->C"} />);
    await waitFor(() => expect(mermaidRender).toHaveBeenCalledTimes(2));
    await waitFor(() => {
      expect(document.querySelectorAll('[data-testid="mermaid-svg"]')).toHaveLength(1);
    });

    expect(() => view.unmount()).not.toThrow();
  });

  it("渲染失败走错误分支，不残留 spinner", async () => {
    mermaidRender.mockRejectedValue(new Error("Syntax error in text"));
    render(<MermaidDiagram code={"graph TD\nA-->B"} />);

    await waitFor(() => {
      expect(screenText("图表渲染失败")).toBeTruthy();
    });
    expect(document.querySelector(".animate-spin")).toBeNull();
  });
});

function screenText(text: string) {
  return Array.from(document.querySelectorAll("span")).find((el) => el.textContent === text);
}
