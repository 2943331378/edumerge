import { render, screen, fireEvent, act } from "@testing-library/react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { Overlay } from "./overlay";

function renderOverlay(props: Partial<React.ComponentProps<typeof Overlay>> = {}) {
  return render(
    <Overlay open onClose={vi.fn()} label="测试弹层" {...props}>
      <button type="button">内容按钮</button>
    </Overlay>,
  );
}

/**
 * Batch 4 弹层原语验证：进出场状态机 / Esc / 背景点击 / 焦点还原。
 */
describe("Overlay 弹层原语", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it("open 时渲染 children 与遮罩", () => {
    renderOverlay();
    expect(screen.getByText("内容按钮")).toBeInTheDocument();
    expect(screen.getByRole("dialog", { name: "测试弹层" })).toBeInTheDocument();
  });

  it("Esc 关闭：调用 onClose", () => {
    const onClose = vi.fn();
    renderOverlay({ onClose });
    fireEvent.keyDown(document, { key: "Escape" });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("背景点击默认关闭", () => {
    const onClose = vi.fn();
    const { container } = renderOverlay({ onClose });
    // 遮罩是 children 前的第一个兄弟节点（aria-hidden）
    fireEvent.click(container.firstChild as HTMLElement);
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("closeOnBackdrop=false 时不因背景点击触发 onClose", () => {
    const onClose = vi.fn();
    const { container } = renderOverlay({ onClose, closeOnBackdrop: false });
    fireEvent.click(container.firstChild as HTMLElement);
    expect(onClose).not.toHaveBeenCalled();
    // Esc 仍然可以关
    fireEvent.keyDown(document, { key: "Escape" });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("关闭后保持挂载播放出场动画，150ms 后才卸载（不再啪地消失）", () => {
    const onClose = vi.fn();
    const { rerender } = render(
      <Overlay open onClose={onClose} label="测试弹层">
        <p>弹层内容</p>
      </Overlay>,
    );
    rerender(
      <Overlay open={false} onClose={onClose} label="测试弹层">
        <p>弹层内容</p>
      </Overlay>,
    );
    // 出场动画期间：仍挂载，且带 animate-out 类
    expect(screen.getByText("弹层内容")).toBeInTheDocument();
    expect(screen.getByRole("dialog").className).toContain("animate-out");
    // 150ms 后真正卸载
    act(() => {
      vi.advanceTimersByTime(160);
    });
    expect(screen.queryByText("弹层内容")).not.toBeInTheDocument();
  });

  it("重新打开取消出场（快速关闭又打开不丢内容）", () => {
    const onClose = vi.fn();
    const { rerender } = render(
      <Overlay open onClose={onClose} label="测试弹层">
        <p>弹层内容</p>
      </Overlay>,
    );
    rerender(
      <Overlay open={false} onClose={onClose} label="测试弹层">
        <p>弹层内容</p>
      </Overlay>,
    );
    // 出场中途立即重新打开
    act(() => {
      vi.advanceTimersByTime(80);
    });
    rerender(
      <Overlay open onClose={onClose} label="测试弹层">
        <p>弹层内容</p>
      </Overlay>,
    );
    expect(screen.getByText("弹层内容")).toBeInTheDocument();
    expect(screen.getByRole("dialog").className).not.toContain("animate-out");
    // 不应再被旧定时器卸载
    act(() => {
      vi.advanceTimersByTime(200);
    });
    expect(screen.getByText("弹层内容")).toBeInTheDocument();
  });

  it("关闭卸载后焦点还原到触发元素", () => {
    const trigger = document.createElement("button");
    trigger.textContent = "触发按钮";
    document.body.appendChild(trigger);
    trigger.focus();
    expect(document.activeElement).toBe(trigger);

    const { rerender } = render(
      <Overlay open onClose={vi.fn()} label="测试弹层">
        <button type="button">弹层内部按钮</button>
      </Overlay>,
    );
    // 打开后初始焦点进入弹层内
    act(() => {
      vi.advanceTimersByTime(60);
    });
    expect(document.activeElement).not.toBe(trigger);

    rerender(
      <Overlay open={false} onClose={vi.fn()} label="测试弹层">
        <button type="button">弹层内部按钮</button>
      </Overlay>,
    );
    act(() => {
      vi.advanceTimersByTime(160);
    });
    // 卸载后焦点还原
    expect(document.activeElement).toBe(trigger);
    document.body.removeChild(trigger);
  });
});
