"use client";

import { useEffect, useState } from "react";
import { cn } from "@/lib/utils";
import { getLearnerDashboard, type LearnerDashboardResponse } from "@/lib/api";
import { Layers, HelpCircle, Flame, X, RotateCcw, ChevronRight, Loader2 } from "lucide-react";
import { toast } from "sonner";

const DISMISS_KEY = "edumerge_today_tasks_dismissed";

function isDismissedToday(): boolean {
  try {
    const val = localStorage.getItem(DISMISS_KEY);
    if (!val) return false;
    return val === new Date().toISOString().slice(0, 10);
  } catch {
    return false;
  }
}

function dismissToday() {
  try {
    localStorage.setItem(DISMISS_KEY, new Date().toISOString().slice(0, 10));
  } catch { /* ignore */ }
}

export function TodayTasksCard({
  activeSessionExists,
  onGoFlashcard,
  onGoQuiz,
}: {
  activeSessionExists: boolean;
  onGoFlashcard: (docId: number) => void;
  onGoQuiz: () => void;
}) {
  const [data, setData] = useState<LearnerDashboardResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [dismissed, setDismissed] = useState(true);
  const [exiting, setExiting] = useState(false);

  useEffect(() => {
    setDismissed(isDismissedToday());
  }, []);

  useEffect(() => {
    if (dismissed || !activeSessionExists) return;
    let cancelled = false;
    setLoading(true);
    getLearnerDashboard()
      .then((d) => { if (!cancelled) setData(d); })
      .catch(() => { toast.error("加载今日任务失败"); })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [dismissed, activeSessionExists]);

  const handleDismiss = () => {
    setExiting(true);
    setTimeout(() => {
      dismissToday();
      setDismissed(true);
      setExiting(false);
    }, 250);
  };

  if (dismissed || !activeSessionExists) return null;

  const totalDue = data?.dueDocs?.reduce((sum, d) => sum + d.dueCount, 0) ?? 0;
  const streak = data?.rhythm?.streakDays ?? 0;
  const reviewedToday = data?.today?.reviewedCards ?? 0;
  const quizToday = data?.today?.quizAttempts ?? 0;

  const topDueDoc = data?.dueDocs?.length
    ? data.dueDocs.reduce((max, d) => (d.dueCount > max.dueCount ? d : max), data.dueDocs[0])
    : null;

  const suggestQuiz = totalDue > 0 && quizToday === 0;

  return (
    <div
      className={cn(
        "absolute top-2 left-2 right-2 z-40",
        exiting
          ? "animate-out fade-out slide-out-to-top-2 duration-200"
          : "animate-in fade-in slide-in-from-top-2 duration-300",
      )}
    >
      <div
        className={cn(
          "flex items-center gap-2 md:gap-3 px-3 md:px-4 py-2 md:py-2.5",
          "rounded-xl border shadow-lg backdrop-blur-md",
          "bg-card/90 border-primary/15",
          loading && "opacity-80",
        )}
      >
        {loading ? (
          <div className="flex items-center gap-2 py-1">
            <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
            <span className="text-xs text-muted-foreground">加载今日任务...</span>
          </div>
        ) : (
          <>
            {/* ── 到期复习 ── */}
            <div className="flex items-center gap-1.5 shrink-0">
              <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-orange-500/10">
                <RotateCcw className="h-3.5 w-3.5 text-orange-500" />
              </div>
              <div className="min-w-0">
                <span
                  className={cn(
                    "text-sm font-semibold tabular-nums",
                    totalDue > 0
                      ? "text-orange-600 dark:text-orange-400"
                      : "text-muted-foreground/60",
                  )}
                >
                  {totalDue}
                </span>
                <span className="text-xs text-muted-foreground ml-0.5">张待复习</span>
              </div>
            </div>

            {/* ── 连续学习 ── */}
            {streak > 0 && (
              <div className="flex items-center gap-1.5 shrink-0">
                <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-amber-500/10">
                  <Flame className="h-3.5 w-3.5 text-amber-500" />
                </div>
                <div className="min-w-0">
                  <span
                    className={cn(
                      "text-sm font-semibold tabular-nums",
                      streak >= 7
                        ? "text-amber-600 dark:text-amber-400"
                        : "text-muted-foreground",
                    )}
                  >
                    {streak}
                  </span>
                  <span className="text-xs text-muted-foreground ml-0.5">天连续</span>
                </div>
              </div>
            )}

            {/* ── 测验建议 ── */}
            {suggestQuiz && (
              <div className="flex items-center gap-1.5 shrink-0">
                <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-blue-500/10">
                  <HelpCircle className="h-3.5 w-3.5 text-blue-500" />
                </div>
                <span className="text-xs text-muted-foreground whitespace-nowrap">待做测验</span>
              </div>
            )}

            {/* ── 今日已完成 ── */}
            {(reviewedToday > 0 || quizToday > 0) && (
              <span className="text-xs text-muted-foreground/60 shrink-0 hidden sm:inline">
                今日已完成 {reviewedToday > 0 ? `${reviewedToday} 张` : ""}
                {reviewedToday > 0 && quizToday > 0 && " · "}
                {quizToday > 0 ? `${quizToday} 题` : ""}
              </span>
            )}

            {/* ── Spacer ── */}
            <div className="flex-1 hidden sm:block" />

            {/* ── 操作按钮 ── */}
            <div className="flex items-center gap-2 shrink-0 ml-auto sm:ml-0">
              {totalDue > 0 && topDueDoc && (
                <button
                  type="button"
                  onClick={() => onGoFlashcard(topDueDoc.docId)}
                  className={cn(
                    "flex items-center gap-1.5 rounded-lg px-3.5",
                    "min-h-[38px]",
                    "bg-primary text-primary-foreground text-sm font-medium",
                    "hover:bg-primary/90 active:scale-[0.97] transition-all",
                    "shadow-sm shadow-primary/20",
                  )}
                >
                  <Layers className="h-3.5 w-3.5" />
                  <span className="hidden sm:inline">开始复习</span>
                  <ChevronRight className="h-3.5 w-3.5 opacity-60" />
                </button>
              )}

              <button
                type="button"
                onClick={onGoQuiz}
                className={cn(
                  "flex items-center gap-1.5 rounded-lg px-3.5",
                  "min-h-[38px]",
                  "border border-border bg-background/80 text-foreground text-sm font-medium",
                  "hover:bg-muted active:scale-[0.97] transition-all",
                )}
              >
                <HelpCircle className="h-3.5 w-3.5" />
                <span className="hidden sm:inline">做测验</span>
              </button>

              {/* Dismiss */}
              <button
                type="button"
                onClick={handleDismiss}
                className="flex h-8 w-8 items-center justify-center rounded-lg text-muted-foreground/50 hover:text-foreground hover:bg-muted transition-all"
                aria-label="关闭今日任务"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
