import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect } from "vitest";
import { MessageBubble, type MessageData } from "./MessageBubble";

describe("MessageBubble", () => {
  it("renders user message content", () => {
    const msg: MessageData = { role: "user", content: "你好" };
    render(<MessageBubble message={msg} />);
    expect(screen.getByText("你好")).toBeInTheDocument();
  });

  it("renders assistant message content", () => {
    const msg: MessageData = { role: "assistant", content: "RAG 是检索增强生成" };
    render(<MessageBubble message={msg} />);
    expect(screen.getByText(/RAG 是检索增强生成/)).toBeInTheDocument();
  });

  it("shows loading skeleton when loading", () => {
    const msg: MessageData = { role: "assistant", content: "", loading: true };
    const { container } = render(<MessageBubble message={msg} />);
    expect(container.querySelector(".animate-pulse")).toBeInTheDocument();
  });

  it("shows error indicator when error", () => {
    const msg: MessageData = { role: "assistant", content: "", error: true };
    const { container } = render(<MessageBubble message={msg} />);
    // Error state shows an icon instead of the default assistant avatar
    expect(container.querySelector("svg")).toBeInTheDocument();
    expect(container.textContent).not.toContain("M");
  });

  it("renders code block with syntax highlighting", () => {
    const msg: MessageData = {
      role: "assistant",
      content: '```python\nprint("hello")\n```',
    };
    render(<MessageBubble message={msg} />);
    expect(screen.getByText("python")).toBeInTheDocument();
    expect(screen.getByText(/print/)).toBeInTheDocument();
  });

  it("renders source references when present", () => {
    const msg: MessageData = {
      role: "assistant",
      content: "答案内容",
      sources: [
        { index: 1, documentId: "doc1", chunkIndex: 0, content: "来源片段", score: 0.85 },
      ],
    };
    render(<MessageBubble message={msg} />);
    expect(screen.getByText(/参考来源/)).toBeInTheDocument();
  });

  it("shows no confidence badge when every source is a lexical fallback", () => {
    // 降级检索的 score 是排序占位值，不参与可信度聚合 → 徽章整体隐藏
    const msg: MessageData = {
      role: "assistant",
      content: "降级回答",
      sources: [
        { index: 1, documentId: "doc1", chunkIndex: 0, content: "兜底片段", score: 1, retrievalMode: "lexical_fallback" },
        { index: 2, documentId: "doc1", chunkIndex: 1, content: "兜底片段2", score: 0.99, retrievalMode: "lexical_fallback" },
      ],
    };
    render(<MessageBubble message={msg} />);
    expect(screen.getByText(/参考来源/)).toBeInTheDocument();
    expect(screen.queryByText(/依据充分/)).not.toBeInTheDocument();
    expect(screen.queryByText(/依据一般/)).not.toBeInTheDocument();
    expect(screen.queryByText(/依据不足/)).not.toBeInTheDocument();
  });

  it("shows document titles in the expanded source list and falls back to the bare number", async () => {
    const msg: MessageData = {
      role: "assistant",
      content: "答案",
      sources: [
        { index: 1, documentId: "3f2504e04f8941d39a0c0305e82c3301", chunkIndex: 0, content: "片段一", score: 0.9, documentTitle: "概率论讲义.pdf" },
        { index: 2, documentId: "0c9d3a4f6b2e48d1a7f5c6e90b1d2a3b", chunkIndex: 1, content: "片段二", score: 0.85 },
      ],
    };
    render(<MessageBubble message={msg} />);
    fireEvent.click(screen.getByText(/参考来源/));
    expect(await screen.findByText("概率论讲义.pdf · 来源 1")).toBeInTheDocument();
    // 无标题来源回退为「来源 N」，不出现悬空分隔符
    expect(screen.getByText("来源 2")).toBeInTheDocument();
  });

  it("renders no source section and no badge for refusal answers without sources", () => {
    const msg: MessageData = {
      role: "assistant",
      content: "在该材料中未找到相关内容，建议换个角度提问。",
    };
    render(<MessageBubble message={msg} />);
    expect(screen.queryByText(/参考来源/)).not.toBeInTheDocument();
    expect(screen.queryByText(/依据/)).not.toBeInTheDocument();
  });

  it("shows breathing cursor while streaming and hides action buttons", () => {
    const msg: MessageData = { role: "assistant", content: "正在输出的内容", loading: true };
    const { container } = render(<MessageBubble message={msg} />);
    // 流式呼吸光标可见
    expect(container.querySelector(".animate-pulse")).toBeInTheDocument();
    // 流式期间不显示保存/反馈按钮（对不完整内容反馈无意义）
    expect(screen.queryByTitle("保存为学习日志")).not.toBeInTheDocument();
    expect(screen.queryByTitle("有帮助")).not.toBeInTheDocument();
  });

  it("shows action buttons and no cursor after streaming completes", () => {
    const msg: MessageData = { role: "assistant", content: "完整的回答内容" };
    const { container } = render(<MessageBubble message={msg} />);
    expect(screen.getByTitle("保存为学习日志")).toBeInTheDocument();
    expect(container.querySelector(".animate-pulse")).not.toBeInTheDocument();
  });
});
