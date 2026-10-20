"use client";

import { ChevronRight, NotebookText } from "lucide-react";

interface ReadyNoteBannerProps {
  fileName: string;
  onGenerateNote: () => void;
}

/** 文档解析完成、尚无笔记时的轻量入口。 */
export function ReadyNoteBanner({ fileName, onGenerateNote }: ReadyNoteBannerProps) {
  return (
    <div className="shrink-0 px-3 md:px-4 pt-2">
      <div className="flex items-center gap-2.5 rounded-lg border border-primary/10 bg-primary/5 px-3 py-1.5 animate-in fade-in slide-in-from-top-2 duration-300">
        <NotebookText className="h-3.5 w-3.5 text-primary/60 shrink-0" />
        <p className="text-xs text-foreground/80 flex-1 min-w-0 truncate">
          <span className="text-muted-foreground">AI 已解析完</span>
          <span className="font-medium text-foreground/90">「{fileName}」</span>
        </p>
        <button
          type="button"
          onClick={onGenerateNote}
          className="inline-flex items-center gap-0.5 rounded-md px-2 py-1 text-xs font-medium text-primary hover:bg-primary/10 transition-colors shrink-0"
        >
          生成笔记
          <ChevronRight className="h-3 w-3 opacity-60" />
        </button>
      </div>
    </div>
  );
}
