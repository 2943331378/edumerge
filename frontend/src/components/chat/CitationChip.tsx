"use client";

import { useId, useState } from "react";
import Link from "next/link";
import { cn } from "@/lib/utils";
import type { SourceRef } from "./MessageBubble";
import { buildSourceHref, hasTrustworthyScore } from "@/lib/source";

interface CitationChipProps {
  index: number;
  sources?: SourceRef[];
  onExpandSources?: () => void;
}

const chipClass = cn(
  "inline-flex items-center justify-center min-w-[16px] h-[16px] px-0.5",
  "rounded-full text-[11px] font-semibold cursor-pointer select-none",
  "bg-primary/10 text-primary hover:bg-primary/20 transition-colors",
  "align-super ml-0.5 -mt-1 leading-none",
  "outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-1",
);

/**
 * 引用角标。
 * - 来源带合法 documentId + chunkIndex：渲染为 <Link> 深链到 /source（键盘 Tab + Enter 可达）。
 * - 定位信息缺失或非法：渲染为 <button>，点击仅展开来源列表（不猜测段落索引）。
 * 悬停与键盘聚焦都会展示摘要气泡。
 */
export function CitationChip({ index, sources, onExpandSources }: CitationChipProps) {
  const [showPopover, setShowPopover] = useState(false);
  const popoverId = useId();
  const source = sources?.find((s) => s.index === index);
  const href = source ? buildSourceHref(source.documentId, source.chunkIndex) : null;
  const showScore = source != null && hasTrustworthyScore(source);

  const handleEnter = () => setShowPopover(true);
  const handleLeave = () => setShowPopover(false);

  const common = {
    onMouseEnter: handleEnter,
    onMouseLeave: handleLeave,
    onFocus: handleEnter,
    onBlur: handleLeave,
    "aria-describedby": showPopover && source ? popoverId : undefined,
    className: chipClass,
  };

  return (
    <span className="relative inline-block">
      <sup>
        {href ? (
          <Link href={href} aria-label={`查看参考来源 ${index} 的原文`} {...common}>
            {index}
          </Link>
        ) : (
          <button
            type="button"
            aria-label={`参考来源 ${index}`}
            onClick={() => onExpandSources?.()}
            {...common}
          >
            {index}
          </button>
        )}
      </sup>

      {showPopover && source && (
        <span
          id={popoverId}
          role="tooltip"
          className="absolute z-50 bottom-full left-1/2 -translate-x-1/2 mb-1.5 w-64 pointer-events-none block"
        >
          <span className="block rounded-lg border bg-popover p-2.5 shadow-md text-xs">
            <span className="flex items-center gap-1.5 mb-1">
              <span className="font-medium text-foreground">
                {/* 标题缺失回退序号；同名文档靠序号区分 */}
                {source.documentTitle ? `${source.documentTitle} · 来源 ${index}` : `来源 ${index}`}
              </span>
              {showScore ? (
                <span className={cn(
                  "text-[11px]",
                  source.score >= 0.9 ? "text-emerald-500" : source.score >= 0.75 ? "text-amber-500" : "text-muted-foreground"
                )}>
                  {(source.score * 100).toFixed(0)}% 相关
                </span>
              ) : (
                <span className="text-[11px] text-muted-foreground">原文匹配（无相关度）</span>
              )}
            </span>
            <span className="block text-muted-foreground line-clamp-4 leading-relaxed">{source.content}</span>
          </span>
        </span>
      )}
    </span>
  );
}
