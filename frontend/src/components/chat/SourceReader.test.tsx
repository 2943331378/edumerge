import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { SourceReader } from "./SourceReader";
import { getDocumentOutline, listSessions, request } from "@/lib/api";

vi.mock("@/lib/api", () => ({
  listSessions: vi.fn(),
  getDocumentOutline: vi.fn(),
  request: vi.fn(),
}));

const UUID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
const target = { documentId: UUID, chunkIndex: 2 };

const chunks = [
  { chunkIndex: 0, content: "第零段内容" },
  { chunkIndex: 1, content: "第一段内容" },
  { chunkIndex: 2, content: "目标段落：牛顿第二定律 F=ma" },
  { chunkIndex: 3, content: "第三段内容" },
];

const outline = {
  outline: {
    sections: [
      {
        id: "a", title: "动力学", level: 1, startChunk: 0, endChunk: 3, children: [
          { id: "b", title: "牛顿定律", level: 2, startChunk: 1, endChunk: 3, children: [] },
        ],
      },
    ],
  },
};

function mockHappyPath() {
  vi.mocked(listSessions).mockResolvedValue([
    { id: 1, docId: 42, docUuid: UUID } as never,
  ]);
  vi.mocked(request).mockResolvedValue(chunks as never);
  vi.mocked(getDocumentOutline).mockResolvedValue(outline as never);
}

describe("SourceReader", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("shows the exact target chunk highlighted with its chapter path and a back-to-outline link", async () => {
    mockHappyPath();
    render(<SourceReader target={target} />);

    const targetEl = await screen.findByText("目标段落：牛顿第二定律 F=ma");
    expect(targetEl.closest("#source-target")).toHaveAttribute("data-chunk-index", "2");
    expect(screen.getByText("动力学 › 牛顿定律")).toBeInTheDocument();
    // 上下文：前后各一段
    expect(screen.getByText("第一段内容")).toBeInTheDocument();
    expect(screen.getByText("第三段内容")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /返回大纲/ })).toHaveAttribute("href", "/?doc=42&step=1");
  });

  it("only reads chunks and outline (no generation endpoints)", async () => {
    mockHappyPath();
    render(<SourceReader target={target} />);
    await screen.findByText("目标段落：牛顿第二定律 F=ma");
    expect(request).toHaveBeenCalledWith("/documents/42/chunks");
    expect(request).toHaveBeenCalledTimes(1);
    expect(getDocumentOutline).toHaveBeenCalledWith(42);
  });

  it("shows a not-found state when no session resolves the document UUID", async () => {
    vi.mocked(listSessions).mockResolvedValue([{ id: 1, docId: 9, docUuid: "other" } as never]);
    render(<SourceReader target={target} />);
    expect(await screen.findByText("未找到来源文档")).toBeInTheDocument();
    expect(request).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: "重试" })).not.toBeInTheDocument();
  });

  it("shows a chunk-missing state (not a blank or chunk 0) when the index is absent", async () => {
    vi.mocked(listSessions).mockResolvedValue([{ id: 1, docId: 42, docUuid: UUID } as never]);
    vi.mocked(request).mockResolvedValue([{ chunkIndex: 0, content: "only" }] as never);
    vi.mocked(getDocumentOutline).mockResolvedValue(outline as never);
    render(<SourceReader target={{ documentId: UUID, chunkIndex: 7 }} />);
    expect(await screen.findByText("未找到该引用片段")).toBeInTheDocument();
    expect(screen.getByText(/第 7 段不在当前文档中/)).toBeInTheDocument();
    // 顶部返回链接与 CTA 同名，两者都应指向大纲
    for (const link of screen.getAllByRole("link", { name: "返回大纲" })) {
      expect(link).toHaveAttribute("href", "/?doc=42&step=1");
    }
  });

  it("renders an invalid-link state without fetching when target is null", async () => {
    render(<SourceReader target={null} />);
    expect(await screen.findByText("引用链接无效")).toBeInTheDocument();
    expect(listSessions).not.toHaveBeenCalled();
    expect(request).not.toHaveBeenCalled();
  });

  it("separates network failure from the empty state and offers retry that recovers", async () => {
    vi.mocked(listSessions)
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValue([{ id: 1, docId: 42, docUuid: UUID } as never]);
    vi.mocked(request).mockResolvedValue(chunks as never);
    vi.mocked(getDocumentOutline).mockResolvedValue(outline as never);

    render(<SourceReader target={target} />);
    expect(await screen.findByText("原文加载失败")).toBeInTheDocument();
    expect(screen.queryByText("未找到来源文档")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "重试" }));
    expect(await screen.findByText("目标段落：牛顿第二定律 F=ma")).toBeInTheDocument();
  });

  it("shows a permission state with no retry for forbidden responses", async () => {
    vi.mocked(listSessions).mockResolvedValue([{ id: 1, docId: 42, docUuid: UUID } as never]);
    vi.mocked(request).mockRejectedValue(new Error("无权访问此文档"));
    vi.mocked(getDocumentOutline).mockResolvedValue(outline as never);
    render(<SourceReader target={target} />);
    expect(await screen.findByText("无权查看该来源")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "重试" })).not.toBeInTheDocument();
    expect(screen.getAllByRole("link", { name: "返回首页" }).length).toBeGreaterThan(0);
  });

  it("degrades gracefully when the outline has not been generated", async () => {
    mockHappyPath();
    vi.mocked(getDocumentOutline).mockRejectedValue(new Error("文档大纲尚未生成"));
    render(<SourceReader target={target} />);
    expect(await screen.findByText("目标段落：牛顿第二定律 F=ma")).toBeInTheDocument();
    expect(screen.getByText(/该文档尚未生成大纲/)).toBeInTheDocument();
  });

  it("offers retry for outline failure without blocking the chunk", async () => {
    mockHappyPath();
    vi.mocked(getDocumentOutline).mockRejectedValueOnce(new TypeError("Failed to fetch"));
    render(<SourceReader target={target} />);
    expect(await screen.findByText("目标段落：牛顿第二定律 F=ma")).toBeInTheDocument();
    expect(screen.getByText("章节信息加载失败")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "重试" }));
    await waitFor(() => expect(screen.getByText("动力学 › 牛顿定律")).toBeInTheDocument());
  });
});
