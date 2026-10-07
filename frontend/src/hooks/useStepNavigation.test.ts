import { renderHook, act } from "@testing-library/react";
import { describe, it, expect, beforeEach } from "vitest";
import { useStepNavigation } from "./useStepNavigation";

describe("useStepNavigation", () => {
  // Batch 4 起步骤持久化到 sessionStorage — 测试间必须清存储，否则恢复逻辑串扰用例
  beforeEach(() => {
    sessionStorage.clear();
  });

  it("defaults to step 1", () => {
    const { result } = renderHook(() => useStepNavigation());
    expect(result.current.currentStep).toBe(1);
  });

  it("goStep navigates to valid step", () => {
    const { result } = renderHook(() => useStepNavigation());
    act(() => result.current.goStep(3));
    expect(result.current.currentStep).toBe(3);
  });

  it("goStep ignores out-of-range values", () => {
    const { result } = renderHook(() => useStepNavigation());
    act(() => result.current.goStep(0));
    expect(result.current.currentStep).toBe(1);
    act(() => result.current.goStep(7));
    expect(result.current.currentStep).toBe(1);
  });

  it("restores persisted step on mount and persists changes (刷新/返回不丢学习位置)", () => {
    sessionStorage.setItem("edumerge_step", "4");
    const { result } = renderHook(() => useStepNavigation());
    // 挂载后从 sessionStorage 恢复上次所在步骤
    expect(result.current.currentStep).toBe(4);
    act(() => result.current.goStep(2));
    expect(sessionStorage.getItem("edumerge_step")).toBe("2");
  });

  it("falls back to step 1 when stored value is invalid", () => {
    sessionStorage.setItem("edumerge_step", "99");
    const { result } = renderHook(() => useStepNavigation());
    expect(result.current.currentStep).toBe(1);
  });

  it("goNext increments step", () => {
    const { result } = renderHook(() => useStepNavigation());
    act(() => result.current.goNext());
    expect(result.current.currentStep).toBe(2);
  });

  it("goNext does not exceed 6", () => {
    const { result } = renderHook(() => useStepNavigation());
    act(() => result.current.goStep(6));
    act(() => result.current.goNext());
    expect(result.current.currentStep).toBe(6);
  });

  it("goPrev decrements step", () => {
    const { result } = renderHook(() => useStepNavigation());
    act(() => result.current.goStep(3));
    act(() => result.current.goPrev());
    expect(result.current.currentStep).toBe(2);
  });

  it("goPrev does not go below 1", () => {
    const { result } = renderHook(() => useStepNavigation());
    act(() => result.current.goPrev());
    expect(result.current.currentStep).toBe(1);
  });
});
