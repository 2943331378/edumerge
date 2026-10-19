"use client";

import { useCallback, useEffect, useRef, type MutableRefObject } from "react";
import { toast } from "sonner";

export interface GenerationTrigger {
  type: string;
  counter: number;
  ts?: number;
}

interface UseStreamGenerationOptions {
  /** 当前文档/学科对应的取消 key */
  abortKey: string;
  /** 跨挂载共享的 AbortController 注册表（模块级 Map） */
  abortRegistry: Map<string, AbortController>;
  /** docId/subjectId 是否存在 */
  enabled: boolean;
  /** 切换文档时重置 30s 冷却 */
  resetKey: string | number | null;
  /** 父层持久化的生成状态（sessionCache） */
  generating: boolean;
  trigger?: GenerationTrigger;
  triggerType: string;
  /** 通过 ref 传入，避免 hook 与 handleGenerate 的声明顺序循环依赖 */
  onTrigger: MutableRefObject<() => void>;
  onTriggerConsumed?: () => void;
  onGeneratingChange?: (v: boolean) => void;
  cooldownMs?: number;
  timeoutMs?: number;
}

export interface StreamGenerationController {
  /** 通过全部前置检查后启动一次生成；返回 null 表示被防重/冷却拦截 */
  begin: () => AbortController | null;
  /** 成功/失败统一收尾；返回 false 表示该 controller 已被新一轮生成取代 */
  finish: (controller: AbortController, options?: { failed?: boolean }) => boolean;
  isCurrent: (controller: AbortController) => boolean;
  isMounted: () => boolean;
  cancel: () => boolean;
}

function clearTimerRef(ref: MutableRefObject<ReturnType<typeof setTimeout> | null>) {
  if (ref.current) {
    clearTimeout(ref.current);
    ref.current = null;
  }
}

/**
 * 流式生成（笔记/导图）共用的生命周期：
 * - 跨挂载 AbortController 注册表
 * - 30s 冷却、290s 超时
 * - generating 缓存回写
 * - 大纲 trigger 消费（60s 新鲜度校验）
 * - mounted 守卫（卸载不 abort，保留既有约定）
 *
 * 视图只负责自己的流式 state 与 API 回调。
 */
export function useStreamGeneration({
  abortKey,
  abortRegistry,
  enabled,
  resetKey,
  generating,
  trigger,
  triggerType,
  onTrigger,
  onTriggerConsumed,
  onGeneratingChange,
  cooldownMs = 30_000,
  timeoutMs = 290_000,
}: UseStreamGenerationOptions): StreamGenerationController {
  const mountedRef = useRef(true);
  const abortRef = useRef<AbortController | null>(null);
  const timeoutRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const lastStartedAtRef = useRef(0);
  const prevCounterRef = useRef<number | undefined>(undefined);

  // 回调放进 ref：避免父组件内联函数每次渲染都重建 trigger effect / begin
  const onTriggerConsumedRef = useRef(onTriggerConsumed);
  const onGeneratingChangeRef = useRef(onGeneratingChange);
  onTriggerConsumedRef.current = onTriggerConsumed;
  onGeneratingChangeRef.current = onGeneratingChange;

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      prevCounterRef.current = undefined;
      // 注意：不 abort、不清 timeout — 后台任务继续，290s 超时仍需生效。
      // 跨挂载状态由 sessionCache 的 generating 标志保证。
    };
  }, []);

  // 切换文档 → 重置冷却
  useEffect(() => {
    lastStartedAtRef.current = 0;
  }, [resetKey]);

  const begin = useCallback((): AbortController | null => {
    if (!enabled) return null;
    if (generating) {
      toast.info("正在生成中，请稍候");
      return null;
    }
    const now = Date.now();
    if (now - lastStartedAtRef.current < cooldownMs) {
      toast.info("生成过于频繁，请稍后再试");
      return null;
    }
    lastStartedAtRef.current = now;

    const controller = new AbortController();
    abortRef.current = controller;
    abortRegistry.set(abortKey, controller);
    timeoutRef.current = setTimeout(() => controller.abort(), timeoutMs);
    onGeneratingChangeRef.current?.(true);
    return controller;
  }, [abortKey, abortRegistry, cooldownMs, enabled, generating, timeoutMs]);

  const finish = useCallback(
    (controller: AbortController, options?: { failed?: boolean }) => {
      clearTimerRef(timeoutRef);
      if (abortRef.current !== controller) return false;
      abortRef.current = null;
      abortRegistry.delete(abortKey);
      if (options?.failed) lastStartedAtRef.current = 0; // 失败/取消不占用冷却
      onGeneratingChangeRef.current?.(false);
      return true;
    },
    [abortKey, abortRegistry],
  );

  const isCurrent = useCallback((controller: AbortController) => {
    return abortRef.current === controller;
  }, []);

  const isMounted = useCallback(() => mountedRef.current, []);

  const cancel = useCallback(() => {
    // 跨挂载取消：本实例未启动的生成从注册表取
    const controller = abortRef.current ?? abortRegistry.get(abortKey);
    if (!controller) return false;
    controller.abort();
    abortRef.current = null;
    abortRegistry.delete(abortKey);
    clearTimerRef(timeoutRef);
    onGeneratingChangeRef.current?.(false);
    onTriggerConsumedRef.current?.();
    toast.info("已取消生成");
    return true;
  }, [abortKey, abortRegistry]);

  // 大纲跳转自动触发（counter 变化 + 60s 新鲜度）
  useEffect(() => {
    const t = trigger;
    if (
      t &&
      t.counter !== prevCounterRef.current &&
      t.type === triggerType &&
      Date.now() - (t.ts ?? 0) < 60_000
    ) {
      prevCounterRef.current = t.counter;
      onTriggerConsumedRef.current?.();
      onTrigger.current();
    } else {
      prevCounterRef.current = t?.counter;
    }
  }, [trigger, triggerType, onTrigger]);

  return { begin, finish, isCurrent, isMounted, cancel };
}
