import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import {
  ChapterMasteryPanel,
  chapterStatusMeta,
  flattenChapters,
  type ChapterNode,
} from "./ChapterMasteryPanel";

const requestMock = vi.fn();

vi.mock("@/lib/api", () => ({
  request: (...args: unknown[]) => requestMock(...args),
}));

function node(partial: Partial<ChapterNode>): ChapterNode {
  return {
    sectionId: "x",
    title: "章",
    level: 1,
    questionCount: 0,
    answered: 0,
    wrong: 0,
    accuracy: null,
    cardCount: 0,
    dueCards: 0,
    status: "NO_QUESTIONS",
    children: [],
    ...partial,
  };
}

const RESPONSE = {
  docId: 7,
  docName: "操作系统",
  hasOutline: true,
  totalQuestions: 4,
  answeredQuestions: 2,
  unmappedQuestions: 1,
  unmappedCards: 0,
  chapters: [
    node({
      sectionId: "s1",
      title: "进程管理",
      questionCount: 3,
      answered: 2,
      wrong: 1,
      accuracy: 50,
      status: "LEARNING",
      dueCards: 2,
      children: [
        node({
          sectionId: "s1-1",
          title: "调度算法",
          level: 2,
          questionCount: 1,
          answered: 1,
          accuracy: 100,
          status: "MASTERED",
        }),
      ],
    }),
    node({ sectionId: "s2", title: "内存管理", level: 1, questionCount: 1, status: "NOT_PRACTICED" }),
  ],
};

describe("ChapterMasteryPanel", () => {
  beforeEach(() => {
    requestMock.mockReset();
  });

  it("requests the server-side chapter endpoint for the given document", async () => {
    requestMock.mockResolvedValue(RESPONSE);
    render(<ChapterMasteryPanel docId={7} />);
    await screen.findByText("进程管理");
    expect(requestMock).toHaveBeenCalledWith("/stats/documents/7/chapters");
  });

  it("renders distinct statuses, tree children and step=1 links", async () => {
    requestMock.mockResolvedValue(RESPONSE);
    render(<ChapterMasteryPanel docId={7} />);
    expect(await screen.findByText("调度算法")).toBeInTheDocument();
    expect(screen.getByText("练习中")).toBeInTheDocument();
    expect(screen.getByText("已掌握")).toBeInTheDocument();
    expect(screen.getByText("未练习")).toBeInTheDocument();
    expect(screen.getByText("50%")).toBeInTheDocument();
    expect(screen.getByText("2 张到期")).toBeInTheDocument();
    expect(screen.getByText(/1 道题、0 张卡片未标注章节/)).toBeInTheDocument();
    const links = screen.getAllByRole("link");
    expect(links.length).toBe(3);
    expect(links.every((a) => a.getAttribute("href") === "/?doc=7&step=1")).toBe(true);
  });

  it("shows error state with retry (not an empty state)", async () => {
    requestMock.mockRejectedValueOnce(new Error("boom"));
    render(<ChapterMasteryPanel docId={7} />);
    expect(await screen.findByText("章节掌握度加载失败")).toBeInTheDocument();
    requestMock.mockResolvedValueOnce(RESPONSE);
    fireEvent.click(screen.getByRole("button", { name: /重试/ }));
    expect(await screen.findByText("进程管理")).toBeInTheDocument();
    expect(requestMock).toHaveBeenCalledTimes(2);
  });

  it("shows empty state when the document has no outline", async () => {
    requestMock.mockResolvedValue({ ...RESPONSE, hasOutline: false, chapters: [] });
    render(<ChapterMasteryPanel docId={7} />);
    expect(await screen.findByText(/还没有章节大纲/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText("章节掌握度加载失败")).toBeNull());
  });
});

describe("chapter helpers", () => {
  it("flattenChapters keeps pre-order with depth", () => {
    const rows = flattenChapters(RESPONSE.chapters);
    expect(rows.map((r) => [r.node.title, r.depth])).toEqual([
      ["进程管理", 0],
      ["调度算法", 1],
      ["内存管理", 0],
    ]);
    expect(flattenChapters(undefined)).toEqual([]);
  });

  it("chapterStatusMeta gives unpracticed and mastered different labels", () => {
    expect(chapterStatusMeta("NOT_PRACTICED").label).not.toBe(chapterStatusMeta("MASTERED").label);
    expect(chapterStatusMeta("NO_QUESTIONS").label).toBe("暂无测验题");
  });
});
