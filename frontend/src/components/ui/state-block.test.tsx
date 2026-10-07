import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import { StateBlock } from "./state-block";

describe("StateBlock", () => {
  it("error variant renders title, description and retry button", () => {
    const onRetry = vi.fn();
    render(
      <StateBlock
        variant="error"
        title="错题本加载失败"
        description="网络或服务异常，请重试。"
        onRetry={onRetry}
      />,
    );
    expect(screen.getByText("错题本加载失败")).toBeInTheDocument();
    expect(screen.getByText("网络或服务异常，请重试。")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /重试/ }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("error variant without onRetry shows no retry button（错误可重试是规范，非强制）", () => {
    render(<StateBlock variant="error" title="出错了" />);
    expect(screen.getByText("出错了")).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("empty variant renders title and no retry affordance", () => {
    render(<StateBlock variant="empty" title="暂无内容" description="还没有数据" />);
    expect(screen.getByText("暂无内容")).toBeInTheDocument();
    expect(screen.getByText("还没有数据")).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("compact mode renders inline row with retry for error", () => {
    const onRetry = vi.fn();
    render(<StateBlock compact variant="error" title="通知加载失败" onRetry={onRetry} />);
    expect(screen.getByText("通知加载失败")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /重试/ }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("supports custom retry label", () => {
    render(<StateBlock variant="error" title="超时" onRetry={() => {}} retryLabel="重新加载" />);
    expect(screen.getByRole("button", { name: /重新加载/ })).toBeInTheDocument();
  });
});
