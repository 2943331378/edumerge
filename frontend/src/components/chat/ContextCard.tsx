"use client";

import { useEffect, useState } from "react";
import { getChatContext, type ChatContext } from "@/lib/api";
import { BookOpen, AlertTriangle, Layers, Lightbulb } from "lucide-react";

export function ContextCard({
  docId,
  onSuggestionClick,
}: {
  docId: number | null;
  onSuggestionClick: (q: string) => void;
}) {
  const [ctx, setCtx] = useState<ChatContext | null>(null);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (!docId) return;
    let cancelled = false;
    setLoading(true);
    getChatContext(docId)
      .then((data) => { if (!cancelled) setCtx(data); })
      .catch(() => {})
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [docId]);

  if (!docId) return null;

  if (loading) {
    return (
      <div className="mx-auto max-w-sm space-y-2 p-4">
        <div className="h-4 w-2/3 animate-pulse rounded bg-muted/60" />
        <div className="h-3 w-1/2 animate-pulse rounded bg-muted/40" />
        <div className="h-3 w-3/4 animate-pulse rounded bg-muted/40" />
      </div>
    );
  }

  if (!ctx) return null;

  const suggestions: string[] = [];
  if (ctx.topWeaknesses.length > 0) {
    suggestions.push(`讲讲「${ctx.topWeaknesses[0].deckName}」最难的点`);
  }
  if (ctx.dueCardsCount > 0) {
    suggestions.push("根据我的错题出5道变式");
  }
  if (ctx.currentSections.length > 0) {
    suggestions.push(`帮我梳理「${ctx.currentSections[0]}」的核心考点`);
  }
  if (suggestions.length === 0) {
    suggestions.push("用大白话讲清本章最难的1个点");
  }

  return (
    <div className="mx-auto max-w-sm space-y-3 p-4">
      <div className="rounded-xl border border-border/50 bg-card p-4 shadow-sm">
        <p className="text-sm font-medium text-foreground">{ctx.docName}</p>
        <div className="mt-2 flex flex-wrap gap-3 text-xs text-muted-foreground">
          {ctx.dueCardsCount > 0 && (
            <span className="inline-flex items-center gap-1">
              <Layers className="h-3 w-3" />
              {ctx.dueCardsCount} 张到期卡
            </span>
          )}
          {ctx.topWeaknesses.length > 0 && (
            <span className="inline-flex items-center gap-1">
              <AlertTriangle className="h-3 w-3" />
              薄弱: {ctx.topWeaknesses.map((w) => w.deckName).join("、")}
            </span>
          )}
        </div>
        {ctx.currentSections.length > 0 && (
          <div className="mt-2 flex flex-wrap gap-1">
            {ctx.currentSections.slice(0, 4).map((s) => (
              <span key={s} className="rounded bg-muted/50 px-1.5 py-0.5 text-[11px] text-muted-foreground">
                <BookOpen className="mr-0.5 inline h-2.5 w-2.5" />{s}
              </span>
            ))}
          </div>
        )}
      </div>

      <div className="space-y-1.5">
        {/* Phase 3: 主动建议 */}
        {ctx.proactiveSuggestion && (
          <div className="rounded-lg border border-primary/20 bg-primary/5 px-3 py-2 mb-2">
            <p className="flex items-start gap-1.5 text-xs text-foreground/80">
              <Lightbulb className="h-3.5 w-3.5 text-primary shrink-0 mt-0.5" />
              <span>{ctx.proactiveSuggestion}</span>
            </p>
          </div>
        )}
        <p className="text-[11px] text-muted-foreground/60">试试问导师：</p>
        {suggestions.map((s) => (
          <button
            key={s}
            type="button"
            onClick={() => onSuggestionClick(s)}
            className="block w-full rounded-lg border border-border/40 bg-muted/10 px-3 py-2 text-left text-xs text-foreground/80 transition-all duration-200 hover:border-primary/30 hover:bg-primary/5 active:scale-[0.99]"
          >
            {s}
          </button>
        ))}
      </div>
    </div>
  );
}
