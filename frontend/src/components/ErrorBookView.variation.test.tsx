import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import type { ErrorBookItem } from "@/lib/api";

vi.mock("@/lib/api", () => ({
  listErrorBook: vi.fn(async (): Promise<ErrorBookItem[]> => [
    {
      quizId: 11,
      question: "错题一",
      options: JSON.stringify(["A. 对", "B. 错"]),
      answer: "A. 对",
      explanation: "解析",
      quizType: "SINGLE",
      errorCount: 2,
      deckId: 1,
    },
  ]),
  listMasteredQuizzes: vi.fn(async () => []),
  markQuizMastered: vi.fn(async () => undefined),
  unmarkQuizMastered: vi.fn(async () => undefined),
}));
vi.mock("sonner", () => ({ toast: { success: vi.fn(), info: vi.fn(), error: vi.fn() } }));
vi.mock("@/components/MathText", () => ({ MathText: ({ text }: { text?: string }) => <span>{text}</span> }));
vi.mock("@/components/QuizVerifyBadge", () => ({ QuizVerifyBadge: () => null }));

import { ErrorBookView } from "./ErrorBookView";

describe("ErrorBookView 单题变式入口", () => {
  it("点击当前错题的变式按钮时把 quizId 交给父视图", async () => {
    const onGenerateVariation = vi.fn();
    render(<ErrorBookView docId={1} onBack={() => {}} onGenerateVariation={onGenerateVariation} />);
    const btn = await screen.findByRole("button", { name: /生成同考点变式题/ });
    fireEvent.click(btn);
    expect(onGenerateVariation).toHaveBeenCalledWith(11);
  });

  it("生成进行中禁用入口并提供取消出口", async () => {
    const onCancel = vi.fn();
    render(
      <ErrorBookView
        docId={1}
        onBack={() => {}}
        onGenerateVariation={() => {}}
        variationBusy
        onCancelVariation={onCancel}
      />,
    );
    const busy = await screen.findByRole("button", { name: /变式题生成中/ });
    expect(busy).toBeDisabled();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    await waitFor(() => expect(onCancel).toHaveBeenCalledTimes(1));
  });

  it("未传入回调（如学科模式）时不展示变式入口", async () => {
    render(<ErrorBookView docId={1} onBack={() => {}} />);
    await screen.findByText("错题一");
    expect(screen.queryByRole("button", { name: /同考点变式题/ })).toBeNull();
  });
});
