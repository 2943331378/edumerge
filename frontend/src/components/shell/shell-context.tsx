"use client";

import { createContext, useCallback, useContext, useEffect, useState } from "react";

const STORAGE_KEY = "edumerge_sidebar_collapsed";

interface ShellContextValue {
  /** 侧栏折叠：桌面 = 折叠为 icon 列，移动 = 抽屉开关 */
  collapsed: boolean;
  toggleCollapsed: () => void;
  setCollapsed: (v: boolean) => void;
}

const ShellContext = createContext<ShellContextValue | null>(null);

/**
 * 全局导航壳状态 — 侧栏折叠状态跨页面共享（localStorage 持久化）。
 * 由 (main)/layout.tsx 提供，NavRail / AppSidebar / 各页面消费。
 */
export function ShellProvider({ children }: { children: React.ReactNode }) {
  const [collapsed, setCollapsedState] = useState(false);

  // 首次挂载从 localStorage 恢复（首帧宽度由 <html data-sidebar> + CSS 预置，避免闪烁）
  useEffect(() => {
    try {
      setCollapsedState(localStorage.getItem(STORAGE_KEY) === "1");
    } catch { /* 隐私模式等场景忽略 */ }
    // React 已接管宽度，移除 inline script 打的预置标记
    document.documentElement.removeAttribute("data-sidebar");
  }, []);

  const setCollapsed = useCallback((v: boolean) => {
    setCollapsedState(v);
    try { localStorage.setItem(STORAGE_KEY, v ? "1" : "0"); } catch { /* ignore */ }
  }, []);

  const toggleCollapsed = useCallback(() => {
    setCollapsedState((prev) => {
      const next = !prev;
      try { localStorage.setItem(STORAGE_KEY, next ? "1" : "0"); } catch { /* ignore */ }
      return next;
    });
  }, []);

  return (
    <ShellContext.Provider value={{ collapsed, toggleCollapsed, setCollapsed }}>
      {children}
    </ShellContext.Provider>
  );
}

export function useShell(): ShellContextValue {
  const ctx = useContext(ShellContext);
  if (!ctx) {
    // 兜底：未包 Provider 时不崩溃（如独立预览页）
    return { collapsed: false, toggleCollapsed: () => {}, setCollapsed: () => {} };
  }
  return ctx;
}
