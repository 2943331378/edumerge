"use client";

import { Folder, X } from "lucide-react";
import { cn } from "@/lib/utils";

interface FolderSuggestionFolder {
  id: number;
  name: string;
  color: string;
}

interface FolderSuggestionToastProps {
  fileName: string;
  folders: FolderSuggestionFolder[];
  onMove: (folderId: number | null) => void;
  onDismiss: () => void;
}

/** 上传成功后的轻量归类提示：按文件名匹配文件夹，其余作为可选项。 */
export function FolderSuggestionToast({
  fileName,
  folders,
  onMove,
  onDismiss,
}: FolderSuggestionToastProps) {
  const fileNameLower = fileName.toLowerCase();
  const suggestedFolder = folders.find((f) => fileNameLower.includes(f.name.toLowerCase()));

  return (
    <div className="fixed bottom-4 left-1/2 -translate-x-1/2 z-[70] w-[calc(100%-2rem)] max-w-md animate-in slide-in-from-bottom-4 duration-300">
      <div className="rounded-xl border border-border bg-card shadow-md p-3 space-y-2.5">
        <div className="flex items-center justify-between">
          <p className="text-sm font-medium text-foreground">上传成功！要归入文件夹吗？</p>
          <button
            type="button"
            onClick={onDismiss}
            className="h-6 w-6 flex items-center justify-center rounded-md text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
            aria-label="关闭文件夹建议"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>
        <div className="flex flex-wrap gap-1.5">
          {folders.map((f) => {
            const isSuggested = suggestedFolder?.id === f.id;
            return (
              <button
                key={f.id}
                type="button"
                onClick={() => onMove(f.id)}
                className={cn(
                  "relative flex items-center gap-1.5 rounded-lg px-3 py-2.5 min-h-[44px] text-sm transition-all",
                  isSuggested
                    ? "bg-primary/15 text-primary font-medium ring-1 ring-primary/30"
                    : "bg-muted/50 text-muted-foreground hover:bg-muted hover:text-foreground",
                )}
              >
                <Folder className="h-3.5 w-3.5 shrink-0" style={{ color: f.color }} />
                <span className="truncate">{f.name}</span>
                {isSuggested && (
                  <span className="text-[11px] bg-primary/20 text-primary rounded px-1 py-0.5 font-medium">
                    推荐
                  </span>
                )}
              </button>
            );
          })}
          <button
            type="button"
            onClick={() => onMove(null)}
            className="flex items-center gap-1.5 rounded-lg px-3 py-2.5 min-h-[44px] text-sm text-muted-foreground hover:bg-muted hover:text-foreground transition-all"
          >
            不归类
          </button>
        </div>
      </div>
    </div>
  );
}
