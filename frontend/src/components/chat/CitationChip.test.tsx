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
});

describe("renderWithCitations", () => {
  it("restores citations without a matching source to plain text", () => {
    render(<>{renderWithCitations("结论见 [9] 与 [段落 1]", [baseSource])}</>);
    expect(screen.getByText(/\[9\]/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "查看参考来源 1 的原文" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /来源 9/ })).not.toBeInTheDocument();
  });
});
