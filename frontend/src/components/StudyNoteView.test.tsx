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

/**
 * 笔记阅读态必须走 KaTeX 渲染管线（2026-10 回归）：
 * 之前阅读分支用的是裸 ReactMarkdown，公式定界符原样输出，且 CommonMark 会把
 * `\,` 这类反斜杠转义吃掉（`f(x)\,dx` 变成 `f(x),dx`），看起来像"公式格式错了"。
 */
describe("StudyNoteView 公式渲染", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    generateStudyNoteStreamMock.mockImplementation((_docId: number, opts: { signal: AbortSignal }) => ({ signal: opts.signal }));
  });

  it("阅读态把行内与独立公式渲染为 KaTeX，且不出现裸定界符", async () => {
    listNoteHistoryMock.mockResolvedValue([
      {
        id: 1,
        deckId: 1,
        docId: 1,
        title: "变限积分",
        createdAt: "2026-10-20T00:00:00",
        content: [
          "概念本质：定积分 $\\int_a^b f(x)\\,dx$ 是一个确定的实数。",
          "",
          "$$\\Phi(x)=\\int_a^x f(t)\\,dt$$",
          "",
          "分隔符不应出现在正文里。",
        ].join("\n"),
      },
    ]);

    const { container } = render(<StudyNoteView docId={1} docStatus="COMPLETED" onGeneratingChange={vi.fn()} />);

    await waitFor(() => expect(container.querySelectorAll(".katex").length).toBeGreaterThanOrEqual(2));
    expect(container.querySelector(".katex-display")).not.toBeNull();
    // 裸 `$` 残留说明走了纯文本分支；MathML 注解里的原始 TeX 不可见，不计入
    expect(container.textContent).not.toContain("$");
    expect(container.textContent).not.toContain("f(x),dx");
  });
});
