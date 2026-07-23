"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";
import type { SourceRef } from "./MessageBubble";

interface CitationChipProps {
  index: number;
  sources?: SourceRef[];
  onExpandSources?: () => void;
}

export function CitationChip({ index, sources, onExpandSources }: CitationChipProps) {
  const [showPopover, setShowPopover] = useState(false);
  const source = sources?.find((s) => s.index === index);

  return (
    <span className="relative inline-block">
      <sup
        className={cn(
          "inline-flex items-center justify-center min-w-[16px] h-[16px] px-0.5",
          "rounded-full text-[10px] font-semibold cursor-pointer select-none",
          "bg-primary/10 text-primary hover:bg-primary/20 transition-colors",
          "align-super ml-0.5 -mt-1 leading-none"
        )}
        onMouseEnter={() => setShowPopover(true)}
        onMouseLeave={() => setShowPopover(false)}
        onClick={() => onExpandSources?.()}
        role="button"
        aria-label={`参考来源 ${index}`}
      >
        {index}
      </sup>

      {showPopover && source && (
        <span className="absolute z-50 bottom-full left-1/2 -translate-x-1/2 mb-1.5 w-64 pointer-events-none block">
          <span className="block rounded-lg border bg-popover p-2.5 shadow-md text-xs">
            <span className="flex items-center gap-1.5 mb-1">
              <span className="font-medium text-foreground">来源 {index}</span>
              <span className={cn(
                "text-[10px]",
                source.score >= 0.9 ? "text-emerald-500" : source.score >= 0.75 ? "text-amber-500" : "text-muted-foreground"
              )}>
                {(source.score * 100).toFixed(0)}% 相关
              </span>
            </span>
            <span className="block text-muted-foreground line-clamp-4 leading-relaxed">{source.content}</span>
          </span>
        </span>
      )}
    </span>
  );
}
