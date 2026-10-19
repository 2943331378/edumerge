import { describe, it, expect, vi, beforeEach } from "vitest";
import { renderHook } from "@testing-library/react";
import type { MutableRefObject } from "react";
import { useStreamGeneration, type GenerationTrigger } from "./useStreamGeneration";

vi.mock("sonner", () => ({
  toast: { info: vi.fn(), error: vi.fn(), success: vi.fn() },
}));

const registry = new Map<string, AbortController>();

function baseProps(overrides: Partial<Parameters<typeof useStreamGeneration>[0]> = {}) {
  const onTrigger = vi.fn();
  const onTriggerRef: MutableRefObject<() => void> = { current: onTrigger };
  const props = {
    abortKey: "note:1",
    abortRegistry: registry,
    enabled: true,
    resetKey: "1",
    generating: false,
    triggerType: "note",
    onTrigger: onTriggerRef,
    onTriggerConsumed: vi.fn(),
    onGeneratingChange: vi.fn(),
    ...overrides,
  };
  return { props, onTrigger };
}

describe("useStreamGeneration", () => {
  beforeEach(() => {
    registry.clear();
    vi.clearAllMocks();
  });

  it("begin 启动任务并回写 generating，finish 收尾", () => {
    const { props } = baseProps();
    const { result } = renderHook(() => useStreamGeneration(props));

    const controller = result.current.begin();
    expect(controller).toBeInstanceOf(AbortController);
    expect(registry.get("note:1")).toBe(controller);
    expect(props.onGeneratingChange).toHaveBeenCalledWith(true);

    expect(result.current.finish(controller!)).toBe(true);
    expect(registry.has("note:1")).toBe(false);
    expect(props.onGeneratingChange).toHaveBeenLastCalledWith(false);
  });

  it("30s 冷却内重复 begin 被拦截", () => {
    const { props } = baseProps();
    const { result } = renderHook(() => useStreamGeneration(props));

    expect(result.current.begin()).not.toBeNull();
    expect(result.current.begin()).toBeNull();
  });

  it("failed finish 重置冷却，允许立即重试", () => {
    const { props } = baseProps();
    const { result } = renderHook(() => useStreamGeneration(props));

    const first = result.current.begin()!;
    result.current.finish(first, { failed: true });
    expect(result.current.begin()).not.toBeNull();
  });

  it("cancel 会 abort 当前 controller 并消费 trigger", () => {
    const { props } = baseProps();
    const { result } = renderHook(() => useStreamGeneration(props));

    const controller = result.current.begin()!;
    expect(result.current.cancel()).toBe(true);
    expect(controller.signal.aborted).toBe(true);
    expect(props.onTriggerConsumed).toHaveBeenCalled();
    expect(props.onGeneratingChange).toHaveBeenLastCalledWith(false);
  });

  it("trigger counter 变化时调用 onTrigger 并消费", () => {
    const { props, onTrigger } = baseProps();
    const { rerender } = renderHook(
      ({ trigger }: { trigger?: GenerationTrigger }) =>
        useStreamGeneration({ ...props, trigger }),
      { initialProps: { trigger: undefined as GenerationTrigger | undefined } },
    );

    rerender({ trigger: { type: "note", counter: 1, ts: Date.now() } });

    expect(onTrigger).toHaveBeenCalledTimes(1);
    expect(props.onTriggerConsumed).toHaveBeenCalledTimes(1);
  });
});
