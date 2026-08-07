"use client";

import { useEffect } from "react";

/**
 * 部署滚动更新兜底：Next 构建会清理旧 chunk，旧标签页按需加载时报
 * "Failed to load chunk / Failed to fetch dynamically imported module"。
 * 捕获后自动刷新一次，拉取新 HTML + 新 chunk；防死循环(仅一次)。
 */
export function ChunkReloadGuard() {
  useEffect(() => {
    if (typeof window === "undefined") return;
    let reloaded = false;
    const onError = (e: ErrorEvent) => {
      const msg = e.message || "";
      if (reloaded) return;
      const hit =
        /Failed to (load|fetch) chunk|Failed to fetch dynamically imported module|Loading chunk|Importing a module script failed/i.test(msg);
      if (hit) {
        reloaded = true;
        try {
          window.location.reload();
        } catch {
          /* ignore */
        }
      }
    };
    // webpack runtime 的 chunk 错误可能走 unhandledrejection 而非 error 事件
    const onRejection = (e: PromiseRejectionEvent) => {
      const msg = e.reason instanceof Error ? e.reason.message : String(e.reason);
      if (reloaded) return;
      if (/Failed to (load|fetch) chunk|Failed to fetch dynamically imported module|Loading chunk|Importing a module script failed/i.test(msg)) {
        reloaded = true;
        try {
          window.location.reload();
        } catch {
          /* ignore */
        }
      }
    };
    window.addEventListener("error", onError);
    window.addEventListener("unhandledrejection", onRejection);
    return () => {
      window.removeEventListener("error", onError);
      window.removeEventListener("unhandledrejection", onRejection);
    };
  }, []);
  return null;
}
