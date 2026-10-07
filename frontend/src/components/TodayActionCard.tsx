"use client";

import { useEffect, useState } from "react";
import { cn } from "@/lib/utils";
import { getLearnerDashboard, type LearnerDashboardResponse } from "@/lib/api";
import { track } from "@/lib/analytics";
import { Layers, X, ChevronRight } from "lucide-react";

const DISMISS_KEY = "edumerge_today_action_dismissed";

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

export type TodayAction = {
  type: "flashcard";
  docId: number;
  docName: string;
  dueCount: number;
};

export interface TodayActionCardProps {
  hasSessions: boolean;
  onAction: (action: TodayAction) => void;
}

/**
 * 极简到期闪卡提醒条
 *
 * 仅在有待复习闪卡时显示一条细横条，其他推荐类型全部砍掉。
 * 用户自己知道要学什么，不需要我们替他们决定。
 */
export function TodayActionCard({
  hasSessions,
  onAction,
}: TodayActionCardProps) {
  const [data, setData] = useState<LearnerDashboardResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [reloadToken, setReloadToken] = useState(0);
  const [dismissed, setDismissed] = useState(true);
  const [exiting, setExiting] = useState(false);

  useEffect(() => {
    setDismissed(isDismissedToday());
  }, []);

  useEffect(() => {
    if (dismissed || !hasSessions) return;
    let cancelled = false;
    setLoading(true);
    setError(false);
    getLearnerDashboard()
      .then((d) => {
        if (!cancelled) setData(d);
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

  const handleDismiss = () => {
    setExiting(true);
    setTimeout(() => {
      dismissToday();
      setDismissed(true);
      setExiting(false);
    }, 200);
  };

  if (dismissed || !hasSessions || loading) return null;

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

  // 只关心到期闪卡
  const totalDue = data?.dueDocs?.reduce((sum, d) => sum + d.dueCount, 0) ?? 0;
  const topDue = data?.dueDocs?.length
    ? data.dueDocs.reduce((max, d) => (d.dueCount > max.dueCount ? d : max), data.dueDocs[0])
    : null;

  if (totalDue === 0 || !topDue) return null;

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
        <Layers className="h-3.5 w-3.5 text-primary/70 shrink-0" />
        <p className="text-xs text-foreground/70 flex-1 min-w-0 truncate">
          <span className="font-medium text-foreground/90">{totalDue} 张</span>
          <span className="text-muted-foreground"> 闪卡待复习</span>
          <span className="text-muted-foreground/50 hidden sm:inline">
            {" "}
            · {topDue.docName}
          </span>
        </p>
        <button
          type="button"
          onClick={() => {
            track({ type: "cta_click", action: "flashcard" });
            onAction({
              type: "flashcard",
              docId: topDue.docId,
              docName: topDue.docName,
              dueCount: topDue.dueCount,
            });
          }}
          className="inline-flex items-center gap-0.5 rounded-md px-2 py-1 text-xs font-medium text-primary hover:bg-primary/10 transition-colors shrink-0"
        >
          去复习
          <ChevronRight className="h-3 w-3 opacity-60" />
        </button>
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

/** @deprecated 使用 TodayActionCard；保留别名避免旧引用断裂 */
export { TodayActionCard as TodayTasksCard };
