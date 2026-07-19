"use client";

import { useEffect, useState, useCallback } from "react";
import { cn } from "@/lib/utils";
import { getRecap, type RecapResponse } from "@/lib/api";
import { BookOpen, Lightbulb, Target, TrendingUp } from "lucide-react";

export function RecapCard() {
  const [data, setData] = useState<RecapResponse | null>(null);
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    try {
      const recap = await getRecap();
      setData(recap);
    } catch {
      setData(null);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  if (loading) {
    return (
      <div
        className="rounded-xl border border-border/50 bg-card/60 p-4 animate-pulse"
        role="status"
        aria-label="加载回顾数据"
      >
        <div className="flex items-start gap-3">
          <div className="h-8 w-1 rounded-full bg-muted" />
          <div className="flex-1 space-y-2">
            <div className="h-4 w-32 rounded bg-muted" />
            <div className="h-3 w-full rounded bg-muted/50" />
            <div className="h-3 w-3/4 rounded bg-muted/50" />
          </div>
        </div>
      </div>
    );
  }

  if (!data) return null;

  const { stats, recapText, actionSuggestion } = data;
  const hasData = stats.totalQuizzes > 0 || stats.totalFlashcards > 0;

  return (
    <div className="rounded-xl border border-primary/10 bg-gradient-to-r from-primary/5 to-transparent p-4">
      <div className="flex items-start gap-3">
        {/* 左侧彩色竖条 */}
        <div className="flex flex-col items-center gap-2 shrink-0">
          <div className="w-1 flex-1 rounded-full bg-gradient-to-b from-primary/60 to-primary/10 min-h-[48px]" />
          <BookOpen className="h-4 w-4 text-primary/60 shrink-0" />
        </div>

        <div className="flex-1 min-w-0">
          <div className="flex items-center gap-2 mb-1">
            <h3 className="text-[11px] font-semibold text-primary/70 uppercase tracking-wider">
              复习回顾
            </h3>
            {data.recapDate && (
              <span className="text-[10px] text-muted-foreground/50">
                {data.recapDate}
              </span>
            )}
          </div>

          {/* LLM 自然语言小结 */}
          <p className="text-sm text-foreground/80 leading-relaxed">
            {recapText}
          </p>

          {/* 行动建议 */}
          {actionSuggestion && (
            <div className="mt-2 flex items-start gap-1.5 rounded-lg bg-primary/10 px-3 py-2">
              <Lightbulb className="h-3.5 w-3.5 text-primary/70 shrink-0 mt-0.5" />
              <p className="text-xs text-primary/80 font-medium">
                {actionSuggestion}
              </p>
            </div>
          )}

          {/* 统计数据 + 薄弱概念 */}
          {hasData && (
            <div className="mt-3 flex flex-wrap items-center gap-3 text-[11px] text-muted-foreground/60">
              {stats.totalQuizzes > 0 && (
                <span className="inline-flex items-center gap-1">
                  <Target className="h-3 w-3" />
                  做题 {stats.totalQuizzes} · 正确 {stats.correctQuizzes}
                  {stats.totalQuizzes > 0 && (
                    <span className={cn(
                      stats.correctQuizzes / stats.totalQuizzes >= 0.7
                        ? "text-emerald-500"
                        : stats.correctQuizzes / stats.totalQuizzes >= 0.5
                          ? "text-amber-500"
                          : "text-red-500",
                    )}>
                      ({Math.round(stats.correctQuizzes / stats.totalQuizzes * 100)}%)
                    </span>
                  )}
                </span>
              )}
              {stats.totalFlashcards > 0 && (
                <span className="inline-flex items-center gap-1">
                  <TrendingUp className="h-3 w-3" />
                  复习卡片 {stats.totalFlashcards}
                </span>
              )}
              {stats.weakConcepts.length > 0 && (
                <span className="inline-flex items-center gap-1">
                  <Target className="h-3 w-3" />
                  薄弱：
                  {stats.weakConcepts.map((wc) => (
                    <span key={wc.conceptId} className="text-red-500">
                      {wc.conceptName}
                    </span>
                  ))}
                </span>
              )}
            </div>
          )}

          {/* 空数据态 */}
          {!hasData && (
            <p className="mt-2 text-[11px] text-muted-foreground/50">
              还没有学习记录，去生成一份测验开始吧
            </p>
          )}
        </div>
      </div>
    </div>
  );
}
