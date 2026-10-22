"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { AlertTriangle, Copy, Check, Inbox, RefreshCw, type LucideIcon } from "lucide-react";

interface StateBlockProps {
  variant: "error" | "empty";
  title: string;
  description?: string;
  /** 自定义图标（默认 error=AlertTriangle, empty=Inbox） */
  icon?: LucideIcon;
  /** error 态的重试回调 — 三态规范要求错误必须给下一步动作 */
  onRetry?: () => void;
  retryLabel?: string;
  /** 错误编号（traceId）— 渲染为「复制编号」动作而非 inline 原文（审计 F2-006） */
  traceId?: string | null;
  /** 空态主 CTA 等补充内容（empty 四件套的第四件由调用方经此传入） */
  children?: React.ReactNode;
  /** 紧凑行内形态（下拉/侧栏等小容器） */
  compact?: boolean;
  className?: string;
}

/**
 * 三态规范容器 — 统一 empty 与 error 的视觉语言（loading 由各视图自管）。
 *
 * 规范（AGENTS.md「前端交互规范」）：
 * - error 必须可见且带下一步动作（重试/返回），禁止把错误渲染成空态；
 * - empty 四件套：图标 + 标题 + 一行原因 + 主 CTA（由调用方通过 children 或自备按钮补充）。
 */
export function StateBlock({
  variant,
  title,
  description,
  icon: IconProp,
  onRetry,
  retryLabel = "重试",
  traceId,
  children,
  compact = false,
  className,
}: StateBlockProps) {
  const Icon = IconProp ?? (variant === "error" ? AlertTriangle : Inbox);
  const [copied, setCopied] = useState(false);

  const copyTrace = () => {
    if (!traceId) return;
    void navigator.clipboard?.writeText(traceId).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  };

  const traceChip = traceId ? (
    <button
      type="button"
      onClick={copyTrace}
      title={traceId}
      className="inline-flex items-center gap-1 rounded px-1 py-0.5 text-[11px] text-muted-foreground/60 underline decoration-dotted transition-colors hover:text-foreground"
    >
      {copied ? <Check className="h-3 w-3" /> : <Copy className="h-3 w-3" />}
      {copied ? "已复制" : `复制错误编号 ${traceId.slice(0, 8)}`}
    </button>
  ) : null;

  if (compact) {
    return (
      <div
        className={cn(
          "flex items-center justify-center gap-1.5 py-3 text-xs",
          variant === "error" ? "text-destructive/80" : "text-muted-foreground/60",
          className,
        )}
      >
        <Icon className="h-3.5 w-3.5 shrink-0" />
        <span className="truncate">{title}</span>
        {variant === "error" && traceChip}
        {variant === "error" && onRetry && (
          <button
            type="button"
            onClick={onRetry}
            className="inline-flex min-h-[32px] items-center gap-1 rounded px-1.5 py-1 font-medium text-primary hover:bg-primary/10 transition-colors"
          >
            <RefreshCw className="h-3 w-3" />
            {retryLabel}
          </button>
        )}
      </div>
    );
  }

  return (
    <div className={cn("flex flex-1 flex-col items-center justify-center gap-4 py-12 text-center", className)}>
      <div
        className={cn(
          "flex h-14 w-14 items-center justify-center rounded-2xl",
          variant === "error" ? "bg-destructive/10 text-destructive" : "bg-muted/60 text-muted-foreground/50",
        )}
      >
        <Icon className="h-6 w-6" />
      </div>
      <div className="space-y-1">
        <p className="text-sm font-medium text-foreground/80">{title}</p>
        {description && (
          <p className="mx-auto max-w-xs text-xs leading-relaxed text-muted-foreground/60">{description}</p>
        )}
        {variant === "error" && traceId && <div className="pt-1">{traceChip}</div>}
      </div>
      {variant === "error" && onRetry && (
        <Button variant="outline" size="sm" className="rounded-xl gap-1.5" onClick={onRetry}>
          <RefreshCw className="h-3.5 w-3.5" />
          {retryLabel}
        </Button>
      )}
      {children}
    </div>
  );
}
