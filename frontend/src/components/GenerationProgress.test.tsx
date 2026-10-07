import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import { GenerationProgress, NOTE_PHASES } from "./GenerationProgress";

describe("GenerationProgress", () => {
  it("running status shows title, current phase and cancel button", () => {
    const onCancel = vi.fn();
    render(
      <GenerationProgress
        phases={NOTE_PHASES}
        title="正在生成学习笔记"
        status="running"
        onCancel={onCancel}
      />,
    );
    expect(screen.getByText("正在生成学习笔记")).toBeInTheDocument();
    // 阶段轮播从第一阶段开始
    expect(screen.getByText(NOTE_PHASES[0].label)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /取消生成/ }));
    expect(onCancel).toHaveBeenCalledTimes(1);
  });

  it("error status shows error message and retry button when onRetry provided", () => {
    const onRetry = vi.fn();
    render(
      <GenerationProgress
        phases={NOTE_PHASES}
        title="生成学习笔记"
        status="error"
        errorMessage="生成中断"
        onRetry={onRetry}
      />,
    );
    expect(screen.getByText("生成中断")).toBeInTheDocument();
    const retry = screen.getByRole("button", { name: /重新生成/ });
    fireEvent.click(retry);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("error status without onRetry shows message but no retry button", () => {
    render(
      <GenerationProgress
        phases={NOTE_PHASES}
        title="生成学习笔记"
        status="error"
        errorMessage="超时"
      />,
    );
    expect(screen.getByText("超时")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /重新生成/ })).not.toBeInTheDocument();
    // 错误态不应出现取消按钮
    expect(screen.queryByRole("button", { name: /取消生成/ })).not.toBeInTheDocument();
  });

  it("success status shows success message", () => {
    render(
      <GenerationProgress
        phases={NOTE_PHASES}
        title="生成学习笔记"
        status="success"
        successMessage="已完成"
      />,
    );
    expect(screen.getByText("已完成")).toBeInTheDocument();
  });
});
