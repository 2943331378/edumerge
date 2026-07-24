"use client";
import { useRouter } from "next/navigation";
import { X, Pin, PinOff, ArrowLeft, Brain } from "lucide-react";

const MODE_LABELS: Record<string, string> = {
  EXPLAIN: "讲解",
  SOCRATIC: "启发",
  EXAM: "应试",
};

interface TutorTopBarProps {
  mode: "docked" | "overlay" | "full";
  docName: string | null;
  tutorMode?: string;
  pinned: boolean;
  onClose: () => void;
  onTogglePin: () => void;
  onOpenMemory: () => void;
}

export function TutorTopBar({ mode, docName, tutorMode, pinned, onClose, onTogglePin, onOpenMemory }: TutorTopBarProps) {
  const router = useRouter();
  const modeLabel = MODE_LABELS[tutorMode ?? "EXPLAIN"] ?? "讲解";
  const subtitle = docName ? `${modeLabel} · ${docName}` : modeLabel;

  return (
    <div className="flex items-center gap-2.5 px-3 h-12 shrink-0 border-b border-border bg-card">
      {mode === "full" ? (
        <button
          type="button"
          onClick={() => router.push("/")}
          className="flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground transition-colors min-w-[44px] min-h-[44px] -ml-1"
          aria-label="返回学习"
        >
          <ArrowLeft className="h-4 w-4" />
          <span>学习</span>
        </button>
      ) : (
        <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-gradient-to-br from-primary to-[oklch(0.45_0.12_45)] text-primary-foreground shadow-sm" aria-hidden="true">
          <span className="font-brand text-sm font-bold leading-none">M</span>
        </div>
      )}

      <div className="flex flex-col min-w-0">
        <span className="text-sm font-semibold text-foreground leading-tight">Merge 导师</span>
        <span className="text-[11px] text-muted-foreground truncate max-w-[200px]">{subtitle}</span>
      </div>

      <div className="ml-auto flex items-center gap-0.5">
        <button
          type="button"
          onClick={onOpenMemory}
          className="flex items-center justify-center h-8 w-8 rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
          title="导师记忆与偏好"
          aria-label="导师记忆与偏好"
        >
          <Brain className="h-4 w-4" />
        </button>
        {mode !== "full" && (
          <button
            type="button"
            onClick={onTogglePin}
            className="flex items-center justify-center h-8 w-8 rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
            title={pinned ? "取消钉住" : "钉住到侧栏"}
            aria-label={pinned ? "取消钉住" : "钉住到侧栏"}
          >
            {pinned ? <Pin className="h-4 w-4 text-[oklch(0.65_0.15_30)]" /> : <PinOff className="h-4 w-4" />}
          </button>
        )}
        <button
          type="button"
          onClick={onClose}
          className="flex items-center justify-center h-8 w-8 rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
          title="关闭"
          aria-label="关闭"
        >
          <X className="h-4 w-4" />
        </button>
      </div>
    </div>
  );
}
