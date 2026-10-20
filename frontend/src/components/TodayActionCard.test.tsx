import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { TodayActionCard } from "./TodayActionCard";
import { toTodayAction, type TodaySuggestion, type TodayTasksResponse } from "@/lib/todayTasks";

const requestMock = vi.fn();

// 数据层从真实 lib/todayTasks → request(/exam/today) 走，只 mock 网络出口
vi.mock("@/lib/api", () => ({
  request: (...args: unknown[]) => requestMock(...args),
}));

function sug(overrides: Partial<TodaySuggestion> & Pick<TodaySuggestion, "type">): TodaySuggestion {
  return {
    docId: 1,
    docName: "操作系统",
    step: 5,
    href: "/?doc=1&step=5",
    count: 1,
    label: "示例",
    ...overrides,
  };
}

function tasks(suggested: TodaySuggestion[]): TodayTasksResponse {
  return { dueCards: 0, suggested, empty: suggested.length === 0 };
}

function localKey(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}

function renderCard(hasSessions = true, onAction = vi.fn()) {
  const utils = render(<TodayActionCard hasSessions={hasSessions} onAction={onAction} />);
  return { ...utils, onAction };
}

describe("TodayActionCard 加载与状态", () => {
  beforeEach(() => {
    requestMock.mockReset();
    localStorage.clear();
  });

  it("renders nothing and does not fetch when user has no sessions", () => {
    const { container } = renderCard(false);
    expect(container.firstChild).toBeNull();
    expect(requestMock).not.toHaveBeenCalled();
  });

  it("fetches the authoritative /exam/today endpoint", async () => {
    requestMock.mockResolvedValue(tasks([]));
    renderCard(true);
    await waitFor(() => expect(requestMock).toHaveBeenCalledTimes(1));
    expect(requestMock).toHaveBeenCalledWith("/exam/today");
  });

  it("shows visible error with retry when load fails（错误不伪装成「没有到期」）", async () => {
    requestMock.mockRejectedValue(new Error("network"));
    const { container } = renderCard(true);
    expect(await screen.findByText("复习提醒加载失败")).toBeInTheDocument();
    expect(container.textContent).not.toContain("闪卡待复习");
  });

  it("clicking retry calls the API again and recovers", async () => {
    requestMock.mockRejectedValueOnce(new Error("network"));
    renderCard(true);
    await screen.findByText("复习提醒加载失败");
    requestMock.mockResolvedValue(tasks([sug({ type: "DUE_CARDS", count: 5, label: "复习《a》的 5 张到期闪卡" })]));
    fireEvent.click(screen.getByRole("button", { name: /重试/ }));
    expect(await screen.findByText("复习《a》的 5 张到期闪卡")).toBeInTheDocument();
    expect(requestMock).toHaveBeenCalledTimes(2);
  });

  it("renders nothing when suggested is empty", async () => {
    requestMock.mockResolvedValue(tasks([]));
    const { container } = renderCard(true);
    await waitFor(() => expect(requestMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(container.firstChild).toBeNull());
  });

  it("does not re-aggregate on the client: no suggestions means no card even with raw signals", async () => {
    // 即便返回里带了 topErrors/dueDocs 等原始字段，UI 也只认 suggested
    requestMock.mockResolvedValue({
      dueCards: 3,
      dueDocs: [{ docId: 1, docName: "a", dueCount: 3 }],
      topErrors: [{ quizId: 9, docId: 1, docName: "a", errorCount: 9 }],
      suggested: [],
      empty: true,
    });
    const { container } = renderCard(true);
    await waitFor(() => expect(requestMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(container.firstChild).toBeNull());
  });
});

describe("TodayActionCard 单 CTA（只展示 suggested[0]）", () => {
  beforeEach(() => {
    requestMock.mockReset();
    localStorage.clear();
  });

  it("shows only the first server-ranked suggestion, ignoring later ones", async () => {
    requestMock.mockResolvedValue(tasks([
      sug({ type: "WRONG_QUESTIONS", docId: 5, docName: "高", count: 4, label: "重做《高》中错 4 次的题目",
        href: "/?doc=5&step=5&errorBook=1" }),
      sug({ type: "UNPRACTICED_DOC", docId: 9, docName: "线代", count: 3, label: "《线代》还没有做过测验",
        href: "/?doc=9&step=5" }),
    ]));
    renderCard(true);
    expect(await screen.findByText("重做《高》中错 4 次的题目")).toBeInTheDocument();
    expect(screen.queryByText(/线代/)).toBeNull();
    expect(screen.getAllByRole("link")).toHaveLength(1);
  });

  it("wrong questions link to the real error book via backend href (errorBook=1)", async () => {
    requestMock.mockResolvedValue(tasks([
      sug({ type: "WRONG_QUESTIONS", docId: 5, label: "重做《操作系统》中错 2 次的题目",
        href: "/?doc=5&step=5&errorBook=1" }),
    ]));
    renderCard(true);
    const link = await screen.findByRole("link", { name: /去重练/ });
    expect(link).toHaveAttribute("href", "/?doc=5&step=5&errorBook=1");
  });

  it("unpracticed section uses step 5 link with honest copy (no precise-practice claim)", async () => {
    requestMock.mockResolvedValue(tasks([
      sug({ type: "UNPRACTICED_SECTION", docId: 7, step: 5, href: "/?doc=7&step=5",
        label: "《操作系统》「进程」有 4 道题尚未作答" }),
    ]));
    renderCard(true);
    const link = await screen.findByRole("link", { name: /去练习/ });
    expect(link).toHaveAttribute("href", "/?doc=7&step=5");
    expect(screen.getByText("《操作系统》「进程」有 4 道题尚未作答")).toBeInTheDocument();
  });

  it("zero-question section and unstarted upload link to outline step 1", async () => {
    requestMock.mockResolvedValue(tasks([
      sug({ type: "NO_QUESTIONS_SECTION", docId: 7, step: 1, href: "/?doc=7&step=1",
        label: "《操作系统》「第二章」还没有测验题，可在大纲中选择生成" }),
    ]));
    const { unmount } = renderCard(true);
    expect(await screen.findByRole("link", { name: /去开始/ })).toHaveAttribute("href", "/?doc=7&step=1");
    unmount();

    requestMock.mockResolvedValue(tasks([
      sug({ type: "UNSTARTED_DOC", docId: 12, step: 1, href: "/?doc=12&step=1",
        label: "《线代》已上传，还没有生成测验，去大纲页开始学习" }),
    ]));
    renderCard(true);
    expect(await screen.findByRole("link", { name: /去开始/ })).toHaveAttribute("href", "/?doc=12&step=1");
  });

  it("flashcard suggestion uses the callback (no href) with the suggested doc", async () => {
    requestMock.mockResolvedValue(tasks([
      sug({ type: "DUE_CARDS", docId: 2, docName: "操作系统", count: 5, label: "复习《操作系统》的 5 张到期闪卡" }),
    ]));
    const { onAction } = renderCard(true);
    const btn = await screen.findByRole("button", { name: /去复习/ });
    expect(screen.queryByRole("link")).toBeNull();
    fireEvent.click(btn);
    expect(onAction).toHaveBeenCalledWith({
      type: "flashcard", docId: 2, docName: "操作系统", dueCount: 5, label: "复习《操作系统》的 5 张到期闪卡",
    });
  });

  it("refuses to render an unsafe (non-internal) href", async () => {
    requestMock.mockResolvedValue(tasks([
      sug({ type: "UNPRACTICED_DOC", href: "https://evil.example/x", label: "x" }),
    ]));
    const { container } = renderCard(true);
    await waitFor(() => expect(requestMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(container.firstChild).toBeNull());
  });
});

describe("toTodayAction 映射", () => {
  it("returns null for missing suggestion", () => {
    expect(toTodayAction(undefined)).toBeNull();
    expect(toTodayAction(null)).toBeNull();
  });

  it("rejects protocol-relative and external hrefs", () => {
    expect(toTodayAction(sug({ type: "WRONG_QUESTIONS", href: "//evil.example" }))).toBeNull();
    expect(toTodayAction(sug({ type: "WRONG_QUESTIONS", href: "/?doc=1&step=5&errorBook=1" }))).not.toBeNull();
  });
});

describe("TodayActionCard 交互", () => {
  beforeEach(() => {
    requestMock.mockReset();
    localStorage.clear();
  });

  it("re-fetches on window focus only after the throttle window (first load counts as fresh)", async () => {
    requestMock.mockResolvedValue(tasks([sug({ type: "DUE_CARDS", count: 1, label: "复习《a》的 1 张到期闪卡" })]));
    renderCard(true);
    await screen.findByText("复习《a》的 1 张到期闪卡");
    fireEvent(window, new Event("focus"));
    // 刚加载完成，节流窗口内不应再次请求
    expect(requestMock).toHaveBeenCalledTimes(1);
  });

  it("dismiss hides the card for today and persists the dismissal", async () => {
    requestMock.mockResolvedValue(tasks([sug({ type: "DUE_CARDS", count: 1, label: "复习《a》的 1 张到期闪卡" })]));
    renderCard(true);
    await screen.findByText("复习《a》的 1 张到期闪卡");
    fireEvent.click(screen.getByRole("button", { name: "关闭提醒" }));
    await waitFor(() => expect(screen.queryByText("复习《a》的 1 张到期闪卡")).toBeNull());
    expect(localStorage.getItem("edumerge_today_action_dismissed")).toBe(localKey(new Date()));
  });

  it("stays hidden on next mount when dismissed today", async () => {
    localStorage.setItem("edumerge_today_action_dismissed", localKey(new Date()));
    const { container } = renderCard(true);
    await new Promise((r) => setTimeout(r, 0));
    expect(requestMock).not.toHaveBeenCalled();
    expect(container.firstChild).toBeNull();
  });
});
