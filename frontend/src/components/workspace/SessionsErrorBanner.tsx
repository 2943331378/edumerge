"use client";

import { AlertTriangle } from "lucide-react";

interface SessionsErrorBannerProps {
  onRetry: () => void;
}

/** 会话列表加载失败：错误可见 + 就地重试，不伪装成空态。 */
export function SessionsErrorBanner({ onRetry }: SessionsErrorBannerProps) {
  return (
    <div role="alert" className="flex shrink-0 items-center gap-2 border-b border-destructive/20 bg-destructive/5 px-3 py-2 text-xs text-destructive md:px-4">
      <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
      <span className="flex-1">会话列表加载失败，可能是网络波动。</span>
      <button
        type="button"
        onClick={onRetry}
        className="rounded-md px-2 py-1 font-medium text-primary transition-colors hover:bg-primary/10"
      >
        重试
      </button>
    </div>
  );
}
