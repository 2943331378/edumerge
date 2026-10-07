import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { StudyNoteView } from "./StudyNoteView";

const listNoteHistoryMock = vi.fn();
const generateStudyNoteStreamMock = vi.fn();
const updateStudyNoteMock = vi.fn();
const deleteStudyNoteMock = vi.fn();

vi.mock("@/lib/api", () => ({
  listNoteHistory: (...args: unknown[]) => listNoteHistoryMock(...args),
  generateStudyNoteStream: (...args: unknown[]) => generateStudyNoteStreamMock(...args),
  updateStudyNote: (...args: unknown[]) => updateStudyNoteMock(...args),
  deleteStudyNote: (...args: unknown[]) => deleteStudyNoteMock(...args),
}));

function renderNote(overrides: Partial<React.ComponentProps<typeof StudyNoteView>> = {}) {
  return render(
    <StudyNoteView
      docId={1}
      docStatus="COMPLETED"
      onGeneratingChange={vi.fn()}
      {...overrides}
    />,
  );
}

/**
 * Batch 3 核心机制验证：
 * 1. 生成状态存于 sessionCache — 视图卸载不清除（cleanup 不再回写 false）
 * 2. 跨挂载取消 — 模块级 AbortController 注册表，重新进入视图后取消仍生效
 */
describe("StudyNoteView 生成任务状态", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    listNoteHistoryMock.mockResolvedValue([]);
    generateStudyNoteStreamMock.mockImplementation((_docId: number, opts: { signal: AbortSignal }) => {
      // 不触发任何回调，模拟"生成仍在进行中"
      return { signal: opts.signal };
    });
  });

  it("unmount 不清除 generating（缓存层状态跨挂载保留）", async () => {
    const onGeneratingChange = vi.fn();
    const { unmount } = renderNote({ onGeneratingChange });

    await screen.findByText("一键生成学习笔记");
    fireEvent.click(screen.getByText("一键生成学习笔记"));

    await waitFor(() => expect(onGeneratingChange).toHaveBeenCalledWith(true));
    unmount();
    // Batch 3 后 cleanup 不再回写 false — 状态保留给缓存（跨步骤连续性）
    expect(onGeneratingChange).not.toHaveBeenCalledWith(false);
  });

  it("重新进入生成中的视图后仍可取消（注册表跨挂载 abort）", async () => {
    // 第一实例：启动生成
    const onGeneratingChange1 = vi.fn();
    const first = renderNote({ onGeneratingChange: onGeneratingChange1 });
    await first.findByText("一键生成学习笔记");
    fireEvent.click(first.getByText("一键生成学习笔记"));
    await waitFor(() => expect(onGeneratingChange1).toHaveBeenCalledWith(true));

    let capturedSignal: AbortSignal | undefined;
    await waitFor(() => {
      expect(generateStudyNoteStreamMock).toHaveBeenCalledTimes(1);
      capturedSignal = (generateStudyNoteStreamMock.mock.calls[0] as [number, { signal: AbortSignal }])[1].signal;
    });

    // 卸载（模拟用户切去别的学习步骤 — 既不 abort 也不丢状态）
    first.unmount();

    // 第二实例：模拟 sessionCache 中 generating=true 的重挂载
    const onGeneratingChange2 = vi.fn();
    render(
      <StudyNoteView docId={1} docStatus="COMPLETED" generating onGeneratingChange={onGeneratingChange2} />,
    );
    // EmptyState 显示"生成中"界面 + 取消按钮
    await screen.findByText(/AI 正在生成学习笔记/);
    fireEvent.click(screen.getByRole("button", { name: /取消生成/ }));

    // 注册表命中：第一实例的 controller 被真实 abort，缓存被回写 false
    await waitFor(() => {
      expect(capturedSignal?.aborted).toBe(true);
      expect(onGeneratingChange2).toHaveBeenCalledWith(false);
    });
  });
});
