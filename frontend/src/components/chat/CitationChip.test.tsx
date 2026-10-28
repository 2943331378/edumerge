import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import { CitationChip } from "./CitationChip";
import { renderWithCitations } from "./citation-utils";
import type { SourceRef } from "./MessageBubble";

const UUID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";

const baseSource: SourceRef = {
  index: 1,
  documentId: UUID,
  chunkIndex: 4,
  content: "光合作用发生在叶绿体中",
  score: 0.92,
};

describe("CitationChip", () => {
  it("renders a keyboard-reachable link to the source deep link", () => {
    render(<CitationChip index={1} sources={[baseSource]} />);
    const link = screen.getByRole("link", { name: "查看参考来源 1 的原文" });
    expect(link).toHaveAttribute("href", `/source?documentId=${UUID}&chunk=4`);
    link.focus();
    expect(link).toHaveFocus();
  });

  it("shows the summary popover on keyboard focus, not only on hover", () => {
    render(<CitationChip index={1} sources={[baseSource]} />);
    expect(screen.queryByRole("tooltip")).not.toBeInTheDocument();
    fireEvent.focus(screen.getByRole("link", { name: "查看参考来源 1 的原文" }));
    expect(screen.getByRole("tooltip")).toHaveTextContent("光合作用发生在叶绿体中");
    expect(screen.getByRole("tooltip")).toHaveTextContent("92% 相关");
  });

  it("falls back to a button that expands sources when chunkIndex is missing or invalid", () => {
    const onExpand = vi.fn();
    const broken = { ...baseSource, chunkIndex: undefined as unknown as number };
    render(<CitationChip index={1} sources={[broken]} onExpandSources={onExpand} />);
    expect(screen.queryByRole("link")).not.toBeInTheDocument();
    const btn = screen.getByRole("button", { name: "参考来源 1" });
    fireEvent.click(btn);
    expect(onExpand).toHaveBeenCalledTimes(1);
  });

  it("never defaults an invalid chunk to 0", () => {
    const bad = { ...baseSource, chunkIndex: -1 };
    render(<CitationChip index={1} sources={[bad]} />);
    expect(screen.queryByRole("link")).not.toBeInTheDocument();
  });

  it("hides the relevance percentage for lexical fallback sources", () => {
    const lexical = { ...baseSource, score: 1, retrievalMode: "lexical_fallback" };
    render(<CitationChip index={1} sources={[lexical]} />);
    fireEvent.focus(screen.getByRole("link", { name: "查看参考来源 1 的原文" }));
    const tip = screen.getByRole("tooltip");
    expect(tip).not.toHaveTextContent("% 相关");
    expect(tip).not.toHaveTextContent("100%");
    expect(tip).toHaveTextContent("原文匹配");
  });

  it("shows the document title in the popover when provided", () => {
    const titled = { ...baseSource, documentTitle: "概率论讲义.pdf" };
    render(<CitationChip index={1} sources={[titled]} />);
    fireEvent.focus(screen.getByRole("link", { name: "查看参考来源 1 的原文" }));
    expect(screen.getByRole("tooltip")).toHaveTextContent("概率论讲义.pdf · 来源 1");
  });

  it("falls back to the bare source number when the title is missing or deleted", () => {
    const untitled = { ...baseSource, documentTitle: null };
    render(<CitationChip index={1} sources={[untitled]} />);
    fireEvent.focus(screen.getByRole("link", { name: "查看参考来源 1 的原文" }));
    expect(screen.getByRole("tooltip")).toHaveTextContent("来源 1");
    expect(screen.getByRole("tooltip")).not.toHaveTextContent("· 来源 1");
  });

  it("distinguishes same-titled documents by the citation number", () => {
    const sameTitle = { ...baseSource, documentTitle: "期中复习.docx", chunkIndex: 4 };
    const sameTitle2: SourceRef = {
      index: 2,
      documentId: "0c9d3a4f6b2e48d1a7f5c6e90b1d2a3b",
      chunkIndex: 9,
      content: "另一份同名文档的片段",
      score: 0.8,
      documentTitle: "期中复习.docx",
    };
    render(
      <>
        <CitationChip index={1} sources={[sameTitle, sameTitle2]} />
        <CitationChip index={2} sources={[sameTitle, sameTitle2]} />
      </>,
    );
    fireEvent.focus(screen.getByRole("link", { name: "查看参考来源 1 的原文" }));
    expect(screen.getByRole("tooltip")).toHaveTextContent("期中复习.docx · 来源 1");
    fireEvent.blur(screen.getByRole("link", { name: "查看参考来源 1 的原文" }));
    fireEvent.focus(screen.getByRole("link", { name: "查看参考来源 2 的原文" }));
    expect(screen.getByRole("tooltip")).toHaveTextContent("期中复习.docx · 来源 2");
  });
});

describe("renderWithCitations", () => {
  it("restores citations without a matching source to plain text", () => {
    render(<>{renderWithCitations("结论见 [9] 与 [段落 1]", [baseSource])}</>);
    expect(screen.getByText(/\[9\]/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "查看参考来源 1 的原文" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /来源 9/ })).not.toBeInTheDocument();
  });

  it("renders repeated citations to the same source as multiple valid chips", () => {
    // 引用出现次数与来源条数允许不等：同一来源被引用两次 → 两个有效芯片
    render(<>{renderWithCitations("开头 [1] …… 结尾再次强调 [1]", [baseSource])}</>);
    const chips = screen.getAllByRole("link", { name: "查看参考来源 1 的原文" });
    expect(chips).toHaveLength(2);
    chips.forEach((chip) => expect(chip).toHaveAttribute("href", `/source?documentId=${UUID}&chunk=4`));
  });

  it("keeps all bracket numbers as plain text when no sources exist", () => {
    render(<>{renderWithCitations("结论见 [1] 与 [段落 2]", [])}</>);
    expect(screen.getByText(/\[1\]/)).toBeInTheDocument();
    expect(screen.queryByRole("link")).not.toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("keeps all bracket numbers as plain text when sources are undefined", () => {
    // 无效引用还原为统一 [N] 纯文本格式（[段落 1] 规范化为 [1]），不渲染任何交互元素
    render(<>{renderWithCitations("结论见 [段落 1]", undefined)}</>);
    expect(screen.getByText(/\[1\]/)).toBeInTheDocument();
    expect(screen.queryByRole("link")).not.toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("maps [段落 N] to the Nth source by index, not document order assumptions", () => {
    const second: SourceRef = {
      index: 2,
      documentId: "0c9d3a4f6b2e48d1a7f5c6e90b1d2a3b",
      chunkIndex: 7,
      content: "第二份资料的片段",
      score: 0.81,
    };
    render(<>{renderWithCitations("对比见 [段落 2]", [baseSource, second])}</>);
    const chip = screen.getByRole("link", { name: "查看参考来源 2 的原文" });
    expect(chip).toHaveAttribute("href", `/source?documentId=0c9d3a4f6b2e48d1a7f5c6e90b1d2a3b&chunk=7`);
  });
});
