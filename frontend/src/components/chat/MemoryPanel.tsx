"use client";

import { useEffect, useState } from "react";
import { getMemoryList, deleteMemory, updatePreferences, type MemoryEntry } from "@/lib/api";
import { X, Trash2, Brain, Settings, Loader2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { toast } from "sonner";

const KIND_LABELS: Record<string, string> = {
  WEAK: "薄弱",
  PREF: "偏好",
  FACT: "事实",
  GOAL: "目标",
};

const KIND_COLORS: Record<string, string> = {
  WEAK: "bg-red-50 text-red-700 border-red-200 dark:bg-red-950/30 dark:text-red-400 dark:border-red-800/50",
  PREF: "bg-blue-50 text-blue-700 border-blue-200 dark:bg-blue-950/30 dark:text-blue-400 dark:border-blue-800/50",
  FACT: "bg-slate-50 text-slate-700 border-slate-200 dark:bg-slate-950/30 dark:text-slate-400 dark:border-slate-800/50",
  GOAL: "bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-950/30 dark:text-emerald-400 dark:border-emerald-800/50",
};

const DETAIL_OPTIONS = [
  { value: "concise", label: "简洁" },
  { value: "standard", label: "标准" },
  { value: "detailed", label: "详细" },
];

export function MemoryPanel({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const [memories, setMemories] = useState<MemoryEntry[]>([]);
  const [preferences, setPreferences] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(false);
  const [tab, setTab] = useState<"memories" | "prefs">("memories");

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setLoading(true);
    getMemoryList()
      .then((data) => {
        if (cancelled) return;
        setMemories(data.memories);
        setPreferences(data.preferences);
      })
      .catch(() => toast.error("加载记忆失败"))
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [open]);

  const handleDelete = async (id: number) => {
    try {
      await deleteMemory(id);
      setMemories((prev) => prev.filter((m) => m.id !== id));
      toast.success("记忆已删除");
    } catch {
      toast.error("删除失败");
    }
  };

  const handlePrefChange = async (key: string, value: string) => {
    const newPrefs = { ...preferences, [key]: value };
    setPreferences(newPrefs);
    try {
      await updatePreferences({ [key]: value });
    } catch {
      toast.error("保存失败");
    }
  };

  if (!open) return null;

  return (
    <div className="absolute inset-0 z-30 flex flex-col bg-card">
      {/* Header */}
      <div className="flex items-center justify-between px-3 h-12 shrink-0 border-b border-border">
        <div className="flex items-center gap-2 text-sm font-medium">
          <Brain className="h-4 w-4 text-primary" />
          <span>导师记忆</span>
        </div>
        <button
          onClick={onClose}
          className="flex items-center justify-center h-8 w-8 rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      {/* Tabs */}
      <div className="flex border-b border-border shrink-0">
        {(["memories", "prefs"] as const).map((t) => (
          <button
            key={t}
            onClick={() => setTab(t)}
            className={`flex-1 py-2.5 text-xs font-medium transition-colors ${
              tab === t
                ? "text-foreground border-b-2 border-primary"
                : "text-muted-foreground hover:text-foreground"
            }`}
          >
            {t === "memories" ? "记忆列表" : "偏好设置"}
          </button>
        ))}
      </div>

      {/* Content */}
      <div className="flex-1 overflow-y-auto">
        {loading ? (
          <div className="flex items-center justify-center h-full">
            <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
          </div>
        ) : tab === "memories" ? (
          memories.length === 0 ? (
            <div className="flex flex-col items-center justify-center h-full gap-2 text-muted-foreground px-6">
              <Brain className="h-8 w-8 opacity-20" />
              <p className="text-xs">暂无学习记忆</p>
              <p className="text-[11px] text-muted-foreground/50 text-center">
                当你做题、复习闪卡或给反馈后，导师会自动记住你的学习情况
              </p>
            </div>
          ) : (
            <div className="divide-y divide-border/50">
              {memories.map((m) => (
                <div
                  key={m.id}
                  className={`flex items-start gap-2.5 px-3 py-2.5 border-l-2 ${KIND_COLORS[m.kind]?.split(" ")[0]?.replace("bg-", "border-l-") ?? ""}`}
                >
                  <span
                    className={`shrink-0 text-[10px] px-1.5 py-0.5 rounded-full border ${KIND_COLORS[m.kind] ?? ""}`}
                  >
                    {KIND_LABELS[m.kind] ?? m.kind}
                  </span>
                  <div className="flex-1 min-w-0">
                    <p className="text-xs text-foreground/80 leading-relaxed">{m.content}</p>
                    {m.evidence && (
                      <p className="text-[10px] text-muted-foreground/50 mt-0.5 truncate">{m.evidence}</p>
                    )}
                  </div>
                  <button
                    onClick={() => handleDelete(m.id)}
                    className="shrink-0 p-1 min-w-[44px] min-h-[44px] flex items-center justify-center rounded text-muted-foreground/30 hover:text-destructive transition-colors"
                    title="删除此记忆"
                  >
                    <Trash2 className="h-3 w-3" />
                  </button>
                </div>
              ))}
            </div>
          )
        ) : (
          <div className="space-y-4 p-4">
            <div>
              <label className="text-xs font-medium text-foreground/80">回答详细程度</label>
              <div className="flex gap-2 mt-1.5">
                {DETAIL_OPTIONS.map((opt) => (
                  <button
                    key={opt.value}
                    onClick={() => handlePrefChange("detailLevel", opt.value)}
                    className={`flex-1 py-2 rounded-lg text-xs border transition-colors ${
                      preferences.detailLevel === opt.value
                        ? "border-primary bg-primary/10 text-primary font-medium"
                        : "border-border/60 text-muted-foreground hover:border-primary/30"
                    }`}
                  >
                    {opt.label}
                  </button>
                ))}
              </div>
            </div>

            <div>
              <label className="text-xs font-medium text-foreground/80">默认教学模式</label>
              <div className="flex gap-2 mt-1.5">
                {[
                  { value: "EXPLAIN", label: "精讲" },
                  { value: "SOCRATIC", label: "启发" },
                  { value: "EXAM", label: "应试" },
                ].map((opt) => (
                  <button
                    key={opt.value}
                    onClick={() => handlePrefChange("defaultMode", opt.value)}
                    className={`flex-1 py-2 rounded-lg text-xs border transition-colors ${
                      preferences.defaultMode === opt.value
                        ? "border-primary bg-primary/10 text-primary font-medium"
                        : "border-border/60 text-muted-foreground hover:border-primary/30"
                    }`}
                  >
                    {opt.label}
                  </button>
                ))}
              </div>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
