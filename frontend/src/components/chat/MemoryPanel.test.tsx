import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, fireEvent, waitFor, within } from "@testing-library/react";

const apiMocks = vi.hoisted(() => ({
  getMemoryList: vi.fn(),
  deleteMemory: vi.fn(),
  updatePreferences: vi.fn(),
  request: vi.fn(),
}));
const traceMocks = vi.hoisted(() => ({ getMemorySource: vi.fn() }));
const toastMocks = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }));

vi.mock("@/lib/api", () => apiMocks);
vi.mock("@/lib/memoryTrace", async (importOriginal) => {
  const actual = await importOriginal<typeof import("@/lib/memoryTrace")>();
  return { ...actual, getMemorySource: traceMocks.getMemorySource };
});
vi.mock("sonner", () => ({ toast: toastMocks }));

import { MemoryPanel } from "./MemoryPanel";

const WEAK_QUIZ = {
  id: 1,
  kind: "WEAK",
  content: "测验正确率仅40%",
  evidence: "quizAttemptId=5, scorePercent=40.0",
  docId: 7,
  createdAt: "2024-05-01T10:20:30",
};
const PREF = {
  id: 2,
  kind: "PREF",
  content: "detailLevel=standard，用户偏好此详细程度",
  evidence: undefined,
  createdAt: "2024-05-01T09:00:00",
};

const LIST = {
  memories: [WEAK_QUIZ, PREF],
  preferences: { detailLevel: "standard", defaultMode: "EXPLAIN" },
};

function renderPanel() {
  return render(<MemoryPanel open onClose={() => {}} />);
}

describe("MemoryPanel", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    apiMocks.getMemoryList.mockResolvedValue(LIST);
    apiMocks.deleteMemory.mockResolvedValue(undefined);
    apiMocks.updatePreferences.mockResolvedValue(undefined);
  });

  it("加载失败展示 error 态并提供重试，而不是空态文案", async () => {
    apiMocks.getMemoryList.mockRejectedValueOnce(new Error("network"));
    renderPanel();

    expect(await screen.findByText("加载记忆失败")).toBeInTheDocument();
    expect(screen.queryByText("暂无学习记忆")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "重试" }));
    expect(await screen.findByText("测验正确率仅40%")).toBeInTheDocument();
    expect(apiMocks.getMemoryList).toHaveBeenCalledTimes(2);
  });

  it("删除必须先经确认：取消不调用接口，确认后才删除", async () => {
    renderPanel();
    await screen.findByText("测验正确率仅40%");

    fireEvent.click(screen.getAllByRole("button", { name: "删除这条记忆" })[0]);
    expect(await screen.findByText("删除这条记忆？")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    await waitFor(() => expect(screen.queryByText("删除这条记忆？")).not.toBeInTheDocument());
    expect(apiMocks.deleteMemory).not.toHaveBeenCalled();

    fireEvent.click(screen.getAllByRole("button", { name: "删除这条记忆" })[0]);
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));
    await waitFor(() => expect(apiMocks.deleteMemory).toHaveBeenCalledWith(1));
    await waitFor(() => expect(screen.queryByText("测验正确率仅40%")).not.toBeInTheDocument());
  });

  it("「我会了」走确认且文案说明只影响这一条记忆", async () => {
    renderPanel();
    await screen.findByText("测验正确率仅40%");

    fireEvent.click(screen.getByRole("button", { name: "我会了" }));
    const dialog = await screen.findByRole("alertdialog");
    expect(within(dialog).getByText("标记为已掌握？")).toBeInTheDocument();
    expect(within(dialog).getByText(/仅影响这一条记忆/)).toBeInTheDocument();
    expect(apiMocks.deleteMemory).not.toHaveBeenCalled();

    fireEvent.click(within(dialog).getByRole("button", { name: "确认移除" }));
    await waitFor(() => expect(apiMocks.deleteMemory).toHaveBeenCalledWith(1));
  });

  it("偏好保存失败时回滚到变更前的选项", async () => {
    apiMocks.updatePreferences.mockRejectedValueOnce(new Error("boom"));
    renderPanel();
    await screen.findByText("测验正确率仅40%");

    fireEvent.click(screen.getByRole("tab", { name: "偏好设置" }));
    const detailed = screen.getByRole("button", { name: "详细" });
    const standard = screen.getByRole("button", { name: "标准" });
    expect(standard).toHaveAttribute("aria-pressed", "true");

    fireEvent.click(detailed);
    expect(detailed).toHaveAttribute("aria-pressed", "true");

    await waitFor(() => expect(toastMocks.error).toHaveBeenCalled());
    expect(standard).toHaveAttribute("aria-pressed", "true");
    expect(detailed).toHaveAttribute("aria-pressed", "false");
  });

  it("查看依据展示来源摘要，并可跳转对应学习步骤", async () => {
    traceMocks.getMemorySource.mockResolvedValueOnce({
      memoryId: 1,
      sourceType: "QUIZ_ATTEMPT",
      status: "AVAILABLE",
      summary: "正确率 40%（2/5 题答对）",
      docId: 7,
      items: [{ prompt: "以下哪项是B+树的特征？", answer: "C", reference: "A", note: "B+树叶子节点有序" }],
    });
    renderPanel();
    await screen.findByText("测验正确率仅40%");

    fireEvent.click(screen.getByRole("button", { name: "查看依据" }));
    expect(traceMocks.getMemorySource).toHaveBeenCalledWith(1);
    expect(await screen.findByText("以下哪项是B+树的特征？")).toBeInTheDocument();
    expect(screen.getByText("正确率 40%（2/5 题答对）")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /前往做测验/ })).toBeInTheDocument();
  });

  it("来源已删除时给出明确状态而不是错误或内容", async () => {
    traceMocks.getMemorySource.mockResolvedValueOnce({
      memoryId: 1,
      sourceType: "QUIZ_ATTEMPT",
      status: "SOURCE_DELETED",
      summary: "原始记录已删除，仅保留这条记忆",
      docId: 7,
      items: [],
    });
    renderPanel();
    await screen.findByText("测验正确率仅40%");

    fireEvent.click(screen.getByRole("button", { name: "查看依据" }));
    expect(await screen.findByText("原始记录已删除，仅保留这条记忆")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /前往/ })).not.toBeInTheDocument();
    expect(screen.queryByText("依据加载失败")).not.toBeInTheDocument();
  });

  it("依据加载失败提供重试", async () => {
    traceMocks.getMemorySource
      .mockRejectedValueOnce(new Error("500"))
      .mockResolvedValueOnce({
        memoryId: 1,
        sourceType: "QUIZ_ATTEMPT",
        status: "AVAILABLE",
        summary: "正确率 40%",
        docId: null,
        items: [],
      });
    renderPanel();
    await screen.findByText("测验正确率仅40%");

    fireEvent.click(screen.getByRole("button", { name: "查看依据" }));
    expect(await screen.findByText("依据加载失败")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "重试" }));
    expect(await screen.findByText("正确率 40%")).toBeInTheDocument();
  });

  it("关闭按钮有无障碍名称", async () => {
    renderPanel();
    await screen.findByText("测验正确率仅40%");
    expect(screen.getByRole("button", { name: "关闭导师记忆" })).toBeInTheDocument();
  });
});
