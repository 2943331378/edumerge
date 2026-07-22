"use client";

import { useEffect, useState, useMemo } from "react";
import { cn } from "@/lib/utils";
import { getLearnerDashboard, type LearnerDashboardResponse } from "@/lib/api";
import { track } from "@/lib/analytics";
import {
  Layers, HelpCircle, Flame, X, ChevronRight, Loader2,
  BookOpen, Sparkles, Upload,
} from "lucide-react";

const DISMISS_KEY = "edumerge_today_action_dismissed";

function localDateKey(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
}

function isDismissedToday(): boolean {
  try {
    const val = localStorage.getItem(DISMISS_KEY);
    if (!val) return false;
    return val === localDateKey();
  } catch {
    return false;
  }
}

function dismissToday() {
  try {
    localStorage.setItem(DISMISS_KEY, localDateKey());
  } catch { /* ignore */ }
}

export type TodayAction =
  | { type: "upload" }
  | { type: "flashcard"; docId: number; docName: string; dueCount: number }
  | { type: "quiz"; docId?: number; reason: "errors" | "weakness" | "routine" }
  | { type: "continue"; docId?: number; step: number; label: string };

export interface TodayActionCardProps {
  /** 是否已有文档会话 */
  hasSessions: boolean;
  /** 无文档时触发上传（主区 empty 已有上传时可不传） */
  onUpload?: () => void;
  onAction: (action: TodayAction) => void;
  /** 无推荐动作时是否仍显示「今日完成」条；默认 false 隐藏 */
  showIdle?: boolean;
}

type ResolvedAction = {
  action: TodayAction;
  title: string;
  subtitle: string;
  cta: string;
  icon: typeof Layers;
  accent: "primary" | "warm";
};

/**
 * 今日一件事 — 单一主 CTA 行动卡
 *
 * 优先级：到期闪卡 > 错题巩固 > 薄弱测验 > 继续学习 > 上传
 */
function resolveAction(
  data: LearnerDashboardResponse | null,
  hasSessions: boolean,
): ResolvedAction | null {
  if (!hasSessions) {
    return {
      action: { type: "upload" },
      title: "开始你的学习",
      subtitle: "上传一份讲义，三分钟后像读书一样学习",
      cta: "上传文档",
      icon: Upload,
      accent: "primary",
    };
  }

  if (!data) return null;

  const totalDue = data.dueDocs?.reduce((sum, d) => sum + d.dueCount, 0) ?? 0;
  const topDue = data.dueDocs?.length
    ? data.dueDocs.reduce((max, d) => (d.dueCount > max.dueCount ? d : max), data.dueDocs[0])
    : null;

  if (totalDue > 0 && topDue) {
    return {
      action: {
        type: "flashcard",
        docId: topDue.docId,
        docName: topDue.docName,
        dueCount: topDue.dueCount,
      },
      title: `复习「${topDue.docName}」`,
      subtitle: `有 ${totalDue} 张闪卡到期，趁热打铁记得更牢`,
      cta: "开始复习",
      icon: Layers,
      accent: "primary",
    };
  }

  const topError = data.topErrors?.[0];
  if (topError && (data.today?.quizAttempts ?? 0) === 0) {
    return {
      action: { type: "quiz", docId: topError.docId, reason: "errors" },
      title: "巩固错题",
      subtitle: topError.docName
        ? `「${topError.docName}」还有未掌握的题目`
        : "把错过的知识点再过一遍",
      cta: "去做测验",
      icon: HelpCircle,
      accent: "primary",
    };
  }

  const weak = data.deckWeaknesses
    ?.filter((d) => d.accuracyRate < 0.6 && d.totalQuestions > 0)
    .sort((a, b) => a.accuracyRate - b.accuracyRate)[0];
  if (weak) {
    return {
      action: { type: "quiz", docId: weak.docId, reason: "weakness" },
      title: `加强「${weak.docName}」`,
      subtitle: `正确率 ${Math.round(weak.accuracyRate * 100)}%，建议再测一轮`,
      cta: "开始测验",
      icon: HelpCircle,
      accent: "primary",
    };
  }

  // 有文档但无紧急任务 → 引导继续读懂/生成
  const progress = data.docProgress?.[0];
  if (progress) {
    const needsCards = progress.totalCards === 0;
    return {
      action: {
        type: "continue",
        docId: progress.docId,
        step: needsCards ? 2 : 4,
        label: progress.docName,
      },
      title: needsCards ? `继续读「${progress.docName}」` : `继续学「${progress.docName}」`,
      subtitle: needsCards
        ? "生成笔记后，闪卡和测验会更有针对性"
        : "今天暂无到期卡片，可以继续深入这份资料",
      cta: needsCards ? "生成笔记" : "继续学习",
      icon: needsCards ? BookOpen : Sparkles,
      accent: "warm",
    };
  }

  return {
    action: { type: "continue", step: 1, label: "学习资料" },
    title: "继续学习",
    subtitle: "从左侧选择一份文档，或打开大纲开始",
    cta: "查看文档",
    icon: BookOpen,
    accent: "warm",
  };
}

export function TodayActionCard({
  hasSessions,
  onUpload,
  onAction,
  showIdle = false,
}: TodayActionCardProps) {
  const [data, setData] = useState<LearnerDashboardResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [dismissed, setDismissed] = useState(true);
  const [exiting, setExiting] = useState(false);

  useEffect(() => {
    setDismissed(isDismissedToday());
  }, []);

  useEffect(() => {
    if (dismissed) return;
    // 无文档时不请求看板，直接展示上传推荐
    if (!hasSessions) return;
    let cancelled = false;
    setLoading(true);
    getLearnerDashboard()
      .then((d) => {
        if (!cancelled) setData(d);
      })
      .catch(() => {
        /* 静默：失败时不挡主路径 */
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [dismissed, hasSessions]);

  const resolved = useMemo(
    () => resolveAction(data, hasSessions),
    [data, hasSessions],
  );

  const handleDismiss = () => {
    setExiting(true);
    setTimeout(() => {
      dismissToday();
      setDismissed(true);
      setExiting(false);
    }, 200);
  };

  if (dismissed) return null;

  // 无紧急任务且不允许 idle 时：有文档但 resolve 出「继续」类且今日已有学习 → 可隐藏
  const reviewedToday = data?.today?.reviewedCards ?? 0;
  const quizToday = data?.today?.quizAttempts ?? 0;
  const totalDue = data?.dueDocs?.reduce((sum, d) => sum + d.dueCount, 0) ?? 0;
  const isDoneToday =
    hasSessions &&
    !loading &&
    data &&
    totalDue === 0 &&
    (reviewedToday > 0 || quizToday > 0) &&
    !(data.topErrors?.length) &&
    !data.deckWeaknesses?.some((d) => d.accuracyRate < 0.6 && d.totalQuestions > 0);

  if (isDoneToday && !showIdle) {
    // 轻量完成条：仅一行，无竞争 CTA
    const streak = data?.rhythm?.streakDays ?? 0;
    return (
      <div
        className={cn(
          "relative z-30 mx-3 mt-2 md:mx-4",
          exiting
            ? "animate-out fade-out slide-out-to-top-1 duration-200"
            : "animate-in fade-in slide-in-from-top-1 duration-300",
        )}
      >
        <div className="flex items-center gap-2 rounded-xl border border-border/40 bg-card/80 backdrop-blur-sm px-3 py-2 shadow-sm">
          <Flame className="h-3.5 w-3.5 text-primary/70 shrink-0" />
          <p className="text-xs text-muted-foreground flex-1 min-w-0">
            今日节奏不错
            {streak > 0 && (
              <span className="text-foreground/70 font-medium"> · 连续 {streak} 天</span>
            )}
            {(reviewedToday > 0 || quizToday > 0) && (
              <span className="hidden sm:inline text-muted-foreground/70">
                {" "}
                · 已完成
                {reviewedToday > 0 ? ` ${reviewedToday} 张` : ""}
                {reviewedToday > 0 && quizToday > 0 ? " ·" : ""}
                {quizToday > 0 ? ` ${quizToday} 次测验` : ""}
              </span>
            )}
          </p>
          <button
            type="button"
            onClick={handleDismiss}
            className="flex h-7 w-7 items-center justify-center rounded-lg text-muted-foreground/40 hover:text-foreground hover:bg-muted transition-colors shrink-0"
            aria-label="关闭今日提示"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
      </div>
    );
  }

  if (!resolved && !loading) return null;

  const Icon = resolved?.icon ?? Sparkles;
  const streak = data?.rhythm?.streakDays ?? 0;

  return (
    <div
      className={cn(
        "relative z-30 mx-3 mt-2 md:mx-4",
        exiting
          ? "animate-out fade-out slide-out-to-top-1 duration-200"
          : "animate-in fade-in slide-in-from-top-1 duration-300",
      )}
    >
      <div
        className={cn(
          "flex items-center gap-3 rounded-xl border px-3 py-2.5 md:px-4 md:py-3",
          "bg-card/90 border-primary/12 shadow-sm backdrop-blur-md",
          loading && "opacity-80",
        )}
      >
        {loading && !resolved ? (
          <div className="flex items-center gap-2 py-0.5">
            <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
            <span className="text-xs text-muted-foreground">在想今天做什么…</span>
          </div>
        ) : (
          <>
            <div
              className={cn(
                "flex h-9 w-9 shrink-0 items-center justify-center rounded-xl",
                resolved?.accent === "warm"
                  ? "bg-secondary text-primary"
                  : "bg-primary/10 text-primary",
              )}
            >
              <Icon className="h-4 w-4" />
            </div>

            <div className="min-w-0 flex-1">
              <p className="text-sm font-medium text-foreground truncate">
                {resolved?.title}
              </p>
              <p className="text-xs text-muted-foreground truncate mt-0.5">
                {resolved?.subtitle}
                {streak > 0 && hasSessions && (
                  <span className="hidden md:inline text-muted-foreground/50">
                    {" "}
                    · 连续 {streak} 天
                  </span>
                )}
              </p>
            </div>

            {resolved && (
              <button
                type="button"
                onClick={() => {
                  track({ type: "cta_click", action: resolved.action.type });
                  if (resolved.action.type === "upload" && onUpload) {
                    onUpload();
                    return;
                  }
                  onAction(resolved.action);
                }}
                className={cn(
                  "inline-flex items-center gap-1 rounded-lg px-3.5 min-h-[38px] shrink-0",
                  "bg-primary text-primary-foreground text-sm font-medium",
                  "hover:bg-primary/90 active:scale-[0.98] transition-all duration-200",
                  "shadow-sm shadow-primary/15",
                )}
              >
                <span>{resolved.cta}</span>
                <ChevronRight className="h-3.5 w-3.5 opacity-70" />
              </button>
            )}

            <button
              type="button"
              onClick={handleDismiss}
              className="flex h-8 w-8 items-center justify-center rounded-lg text-muted-foreground/40 hover:text-foreground hover:bg-muted transition-colors shrink-0"
              aria-label="关闭今日推荐"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </>
        )}
      </div>
    </div>
  );
}

/** @deprecated 使用 TodayActionCard；保留别名避免旧引用断裂 */
export { TodayActionCard as TodayTasksCard };
