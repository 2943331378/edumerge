"use client";

import { useEffect, useRef, useState } from "react";
import { cn } from "@/lib/utils";
import { track } from "@/lib/analytics";
import {
  fetchTodayTasks,
  toTodayAction,
  type TodayAction,
  type TodayTasksResponse,
} from "@/lib/todayTasks";
import { Layers, X, ChevronRight, RotateCcw, BookOpen, type LucideIcon } from "lucide-react";

const DISMISS_KEY = "edumerge_today_action_dismissed";
/** 窗口重新聚焦时刷新的最小间隔，避免频繁切窗口时打接口 */
const FOCUS_REFRESH_MIN_MS = 30_000;

function localDateKey(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
}

function isDismissedToday(): boolean {
  try {
    return localStorage.getItem(DISMISS_KEY) === localDateKey();
  } catch {
    return false;
  }
}

function dismissToday() {
  try {
    localStorage.setItem(DISMISS_KEY, localDateKey());
  } catch { /* ignore */ }
}

export type { TodayAction };

export interface TodayActionCardProps {
  hasSessions: boolean;
  /** 仅 flashcard 类行动走此回调（学习页切到 step 4）；其余为真实链接 */
  onAction: (action: TodayAction) => void;
}

/** 行动类型 → 图标与 CTA 文案（文案只描述真实去向，不假称精准开练） */
function ctaFor(action: TodayAction): { Icon: LucideIcon; text: string } {
  if (action.type === "flashcard") return { Icon: Layers, text: "去复习" };
  switch (action.kind) {
    case "WRONG_QUESTIONS":
      return { Icon: RotateCcw, text: "去重练" };
    case "UNPRACTICED_SECTION":
    case "UNPRACTICED_DOC":
      return { Icon: BookOpen, text: "去练习" };
    default:
      return { Icon: BookOpen, text: "去开始" };
  }
}

/**
 * 极简今日行动提醒条
 *
 * 数据源：GET /exam/today 的 suggested（后端已按优先级排序），只取第一条展示。
 * 用户自己知道要学什么，我们只给出"现在最该做的那一件事"。
 */
export function TodayActionCard({
  hasSessions,
  onAction,
}: TodayActionCardProps) {
  const [data, setData] = useState<TodayTasksResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [reloadToken, setReloadToken] = useState(0);
  const [dismissed, setDismissed] = useState(true);
  const [exiting, setExiting] = useState(false);
  const lastLoadedAt = useRef(0);

  useEffect(() => {
    setDismissed(isDismissedToday());
  }, []);

  useEffect(() => {
    if (dismissed || !hasSessions) return;
    let cancelled = false;
    setLoading(true);
    setError(false);
    fetchTodayTasks()
      .then((d) => {
        if (cancelled) return;
        setData(d);
        lastLoadedAt.current = Date.now();
      })
      .catch(() => {
        if (!cancelled) setError(true);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [dismissed, hasSessions, reloadToken]);

  // 从其他页面/标签回来时刷新（节流），保证"已复习完"后提醒及时消失
  useEffect(() => {
    if (dismissed || !hasSessions) return;
    const refreshIfStale = () => {
      if (document.visibilityState === "hidden") return;
      if (Date.now() - lastLoadedAt.current < FOCUS_REFRESH_MIN_MS) return;
      setReloadToken((t) => t + 1);
    };
    window.addEventListener("focus", refreshIfStale);
    document.addEventListener("visibilitychange", refreshIfStale);
    return () => {
      window.removeEventListener("focus", refreshIfStale);
      document.removeEventListener("visibilitychange", refreshIfStale);
    };
  }, [dismissed, hasSessions]);

  const handleDismiss = () => {
    setExiting(true);
    setTimeout(() => {
      dismissToday();
      setDismissed(true);
      setExiting(false);
    }, 200);
  };

  // 仅首次加载时隐藏；已有数据的后台刷新不闪烁
  if (dismissed || !hasSessions || (loading && !data)) return null;

  // 加载失败 → 给出可见的错误与重试出口（不伪装成"没有到期"）
  if (error) {
    return (
      <div className="relative z-30 mx-3 mt-2 md:mx-4">
        <div className="flex items-center gap-2 rounded-lg border border-destructive/15 bg-destructive/5 px-3 py-1.5">
          <p className="text-xs text-destructive/80 flex-1 min-w-0 truncate">复习提醒加载失败</p>
          <button
            type="button"
            onClick={() => setReloadToken((t) => t + 1)}
            className="text-xs font-medium text-primary hover:bg-primary/10 rounded px-1.5 py-1 transition-colors shrink-0"
          >
            重试
          </button>
        </div>
      </div>
    );
  }

  // 只取后端权威的第一条建议；无建议或无法安全映射则不展示
  const action = toTodayAction(data?.suggested?.[0]);
  if (!action) return null;

  const { Icon, text: ctaText } = ctaFor(action);
  const ctaClass =
    "inline-flex items-center gap-0.5 rounded-md px-2 py-1 text-xs font-medium text-primary hover:bg-primary/10 transition-colors shrink-0 no-underline";
  const trackKey = action.type === "flashcard" ? "flashcard" : action.kind;

  return (
    <div
      className={cn(
        "relative z-30 mx-3 mt-2 md:mx-4",
        exiting
          ? "animate-out fade-out slide-out-to-top-1 duration-200"
          : "animate-in fade-in slide-in-from-top-1 duration-300",
      )}
    >
      <div className="flex items-center gap-2.5 rounded-lg border border-primary/15 bg-primary/5 px-3 py-1.5">
        <Icon className="h-3.5 w-3.5 text-primary/70 shrink-0" />
        <p className="text-xs text-foreground/70 flex-1 min-w-0 truncate">{action.label}</p>
        {action.type === "flashcard" ? (
          <button
            type="button"
            onClick={() => {
              track({ type: "cta_click", action: trackKey });
              onAction(action);
            }}
            className={ctaClass}
          >
            {ctaText}
            <ChevronRight className="h-3 w-3 opacity-60" />
          </button>
        ) : (
          // 锚链接：整页跳转，让首页深链（/?doc&step[&errorBook=1]）在挂载时重新消费
          <a
            href={action.href}
            onClick={() => track({ type: "cta_click", action: trackKey })}
            className={ctaClass}
          >
            {ctaText}
            <ChevronRight className="h-3 w-3 opacity-60" />
          </a>
        )}
        <button
          type="button"
          onClick={handleDismiss}
          className="flex h-6 w-6 items-center justify-center rounded text-muted-foreground/30 hover:text-foreground hover:bg-muted/50 transition-colors shrink-0"
          aria-label="关闭提醒"
        >
          <X className="h-3 w-3" />
        </button>
      </div>
    </div>
  );
}
