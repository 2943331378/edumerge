"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { Loader2, CheckCircle2, XCircle, Zap } from "lucide-react";
import { cn } from "@/lib/utils";

interface ConfirmActionCardProps {
  actionId: string;
  toolName: string;
  description: string;
  onConfirm: (actionId: string) => void;
  confirming?: boolean;
  confirmed?: boolean;
  cancelled?: boolean;
  onCancel?: () => void;
  result?: string;
}

function parseResultSummary(result?: string): string | null {
  if (!result) return null;
  try {
    const top = JSON.parse(result);
    // action_result SSE 事件格式: { toolName, result: "<inner json>" }
    const inner = typeof top.result === "string" ? JSON.parse(top.result) : top;
    const parts: string[] = [];
    // ChapterGenerateService 返回字段: quizzesGenerated, cardsGenerated, quizDeckId, cardDeckId
    if (inner.quizzesGenerated != null) parts.push(`${inner.quizzesGenerated} 道测验题`);
    if (inner.cardsGenerated != null) parts.push(`${inner.cardsGenerated} 张闪卡`);
    if ((inner.quizDeckId != null || inner.cardDeckId != null) && parts.length > 0) {
      return `已生成 ${parts.join("、")}`;
    }
    // 也兼容顶层直接有 quizCount/cardCount 的情况
    const topParts: string[] = [];
    if (top.quizCount != null) topParts.push(`${top.quizCount} 道测验题`);
    if (top.cardCount != null) topParts.push(`${top.cardCount} 张闪卡`);
    if (topParts.length > 0) return `已生成 ${topParts.join("、")}`;
    if (inner.error) return `生成失败: ${inner.error}`;
    if (inner.message) return inner.message;
    if (inner.extracted != null) return `已提取 ${inner.extracted} 条考点笔记`;
    if (top.error) return `生成失败: ${top.error}`;
    return null;
  } catch {
    return null;
  }
}

export function ConfirmActionCard({
  actionId,
  toolName,
  description,
  onConfirm,
  confirming,
  confirmed,
  cancelled,
  onCancel,
  result,
}: ConfirmActionCardProps) {
  if (confirmed) {
    const summary = parseResultSummary(result);
    return (
      <div className="py-2 px-3 rounded-lg bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 text-xs">
        <div className="flex items-center gap-2 text-emerald-700 dark:text-emerald-400">
          <CheckCircle2 className="h-3.5 w-3.5 shrink-0" />
          <span>{description} — 已确认执行</span>
        </div>
        {summary && (
          <p className="mt-1.5 text-emerald-600 dark:text-emerald-300">{summary}</p>
        )}
      </div>
    );
  }

  if (cancelled) {
    return (
      <div className="flex items-center gap-2 py-2 px-3 rounded-lg bg-muted/50 border border-border/50 text-xs text-muted-foreground">
        <XCircle className="h-3.5 w-3.5 shrink-0" />
        <span>{description} — 已取消</span>
      </div>
    );
  }

  return (
    <div className="py-2.5 px-3 rounded-lg bg-amber-50 dark:bg-amber-950/20 border border-amber-200 dark:border-amber-800/50">
      <div className="flex items-center gap-2 mb-2">
        <Zap className="h-3.5 w-3.5 text-amber-600 dark:text-amber-400 shrink-0" />
        <span className="text-xs font-medium text-amber-800 dark:text-amber-300">
          {description}
        </span>
      </div>
      <div className="flex items-center gap-2">
        <Button
          size="sm"
          className="h-6 px-3 text-xs"
          onClick={() => onConfirm(actionId)}
          disabled={confirming}
        >
          {confirming ? (
            <>
              <Loader2 className="h-3 w-3 animate-spin mr-1" />
              执行中...
            </>
          ) : (
            "确认执行"
          )}
        </Button>
        <Button
          size="sm"
          variant="ghost"
          className="h-6 px-3 text-xs text-muted-foreground"
          onClick={onCancel}
          disabled={confirming}
        >
          取消
        </Button>
      </div>
    </div>
  );
}
