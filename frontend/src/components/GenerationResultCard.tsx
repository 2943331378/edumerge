"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import {
  CheckCircle2, ArrowRight, RefreshCw, Pencil, Sparkles,
} from "lucide-react";

export interface GenerationResultCardProps {
  /** 摘要标题，如「笔记已生成」 */
  title: string;
  /** 摘要统计列表 */
  stats: { label: string; value: string }[];
  /** 主 CTA 文案 */
  ctaLabel: string;
  /** 主 CTA 点击 */
  onCta: () => void;
  /** 重新生成 */
  onRegenerate?: () => void;
  /** 编辑/预览 */
  onEdit?: () => void;
  /** 自定义子内容 */
  children?: React.ReactNode;
}

/**
 * 生成结果摘要卡 — 生成完成后展示「下一步」
 *
 * 设计原则：
 * - 替代 toast-only 的完成通知
 * - 清晰的统计摘要 + 单一主 CTA
 * - 次要操作（重新生成、编辑）收入底部
 */
export function GenerationResultCard({
  title,
  stats,
  ctaLabel,
  onCta,
  onRegenerate,
  onEdit,
  children,
}: GenerationResultCardProps) {
  const [exiting, setExiting] = useState(false);
  const [dismissed, setDismissed] = useState(false);

  if (dismissed) return null;

  return (
    <div
      className={cn(
        "w-full max-w-md mx-auto",
        exiting
          ? "animate-out fade-out slide-out-to-top-1 duration-200"
          : "animate-in fade-in slide-in-from-top-2 duration-300",
      )}
    >
      <div className="rounded-2xl border border-teal-500/20 bg-card/90 backdrop-blur-sm p-5 shadow-sm">
        {/* 头部 */}
        <div className="flex items-center gap-2 mb-4">
          <div className="flex h-8 w-8 items-center justify-center rounded-xl bg-teal-500/10">
            <CheckCircle2 className="h-4 w-4 text-teal-600 dark:text-teal-400" />
          </div>
          <h3 className="text-sm font-semibold text-foreground">{title}</h3>
        </div>

        {/* 统计网格 */}
        <div className="grid grid-cols-2 gap-2 mb-4">
          {stats.map((stat) => (
            <div
              key={stat.label}
              className="rounded-lg bg-muted/40 px-3 py-2 text-center"
            >
              <p className="text-lg font-bold text-foreground tabular-nums leading-tight">
                {stat.value}
              </p>
              <p className="text-[11px] text-muted-foreground">{stat.label}</p>
            </div>
          ))}
        </div>

        {/* 自定义子内容 */}
        {children}

        {/* 主 CTA */}
        <Button
          onClick={onCta}
          className="w-full h-10 rounded-xl gap-1.5 bg-primary text-primary-foreground hover:bg-primary/90 shadow-sm shadow-primary/15 mt-1"
        >
          <Sparkles className="h-3.5 w-3.5" />
          {ctaLabel}
          <ArrowRight className="h-3.5 w-3.5 opacity-70" />
        </Button>

        {/* 次要操作 */}
        {(onRegenerate || onEdit) && (
          <div className="flex items-center justify-center gap-3 mt-3">
            {onEdit && (
              <button
                type="button"
                onClick={onEdit}
                className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground transition-colors"
              >
                <Pencil className="h-3 w-3" />
                编辑预览
              </button>
            )}
            {onRegenerate && (
              <button
                type="button"
                onClick={() => {
                  setExiting(true);
                  setTimeout(onRegenerate, 200);
                }}
                className="inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground transition-colors"
              >
                <RefreshCw className="h-3 w-3" />
                重新生成
              </button>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
