"use client";

import { useEffect, useState } from "react";
import { getMemoryList, deleteMemory, updatePreferences, type MemoryEntry } from "@/lib/api";
import {
  evidenceSourceType,
  formatMemoryTime,
  getMemorySource,
  sourceJumpHref,
  SOURCE_JUMP_STEP,
  SOURCE_TYPE_LABELS,
  type MemorySourceResponse,
} from "@/lib/memoryTrace";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { StateBlock } from "@/components/ui/state-block";
import { X, Trash2, Brain, Loader2, ChevronDown, ChevronUp, ArrowRight } from "lucide-react";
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

const MODE_OPTIONS = [
  { value: "EXPLAIN", label: "精讲" },
  { value: "SOCRATIC", label: "启发" },
  { value: "EXAM", label: "应试" },
];

const ITEM_LABELS: { key: "prompt" | "answer" | "reference" | "note"; label: string }[] = [
  { key: "prompt", label: "题目 / 问题" },
  { key: "answer", label: "作答 / 回复" },
  { key: "reference", label: "参考" },
  { key: "note", label: "解析 / 反馈" },
];

type LoadState = "loading" | "ready" | "error";
type SourceEntry =
  | { state: "loading" }
  | { state: "error" }
  | { state: "ok"; data: MemorySourceResponse };

export function MemoryPanel({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const [memories, setMemories] = useState<MemoryEntry[]>([]);
  const [preferences, setPreferences] = useState<Record<string, string>>({});
  const [loadState, setLoadState] = useState<LoadState>("loading");
  const [reloadNonce, setReloadNonce] = useState(0);
  const [tab, setTab] = useState<"memories" | "prefs">("memories");
  const [expandedId, setExpandedId] = useState<number | null>(null);
  const [sources, setSources] = useState<Record<number, SourceEntry>>({});
  const [savingPreference, setSavingPreference] = useState(false);
  const { confirm, dialog } = useConfirmDialog();

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setLoadState("loading");
    setExpandedId(null);
    setSources({});
    getMemoryList()
      .then((data) => {
        if (cancelled) return;
        setMemories(data.memories);
        setPreferences(data.preferences);
        setLoadState("ready");
      })
      .catch(() => {
        if (!cancelled) setLoadState("error");
      });
    return () => { cancelled = true; };
  }, [open, reloadNonce]);

  const loadSource = (id: number) => {
    setSources((prev) => ({ ...prev, [id]: { state: "loading" } }));
    getMemorySource(id)
      .then((data) => setSources((prev) => ({ ...prev, [id]: { state: "ok", data } })))
      .catch(() => setSources((prev) => ({ ...prev, [id]: { state: "error" } })));
  };

  const toggleSource = (id: number) => {
    if (expandedId === id) {
      setExpandedId(null);
      return;
    }
    setExpandedId(id);
    if (!sources[id]) loadSource(id);
  };

  /** intent=mastered 为「我会了」（撤销薄弱记忆），delete 为通用删除；二者都是不可恢复的移除 */
  const removeMemory = async (m: MemoryEntry, intent: "delete" | "mastered") => {
    const mastered = intent === "mastered";
    const ok = await confirm(
      mastered
        ? {
            title: "标记为已掌握？",
            description: "将移除这条薄弱记忆，导师将不再据此强调该知识点。仅影响这一条记忆，原测验、闪卡与对话记录保留。移除后无法恢复。",
            confirmLabel: "确认移除",
            destructive: true,
          }
        : {
            title: "删除这条记忆？",
            description: "删除后导师将不再参考这条记忆调整讲解。仅删除这一条，原始记录保留。删除后无法恢复。",
            confirmLabel: "删除",
            destructive: true,
          },
    );
    if (!ok) return;
    try {
      await deleteMemory(m.id);
      setMemories((prev) => prev.filter((x) => x.id !== m.id));
      toast.success(mastered ? "已标记为掌握" : "记忆已删除");
    } catch {
      toast.error("删除失败，请重试");
    }
  };

  const handlePrefChange = async (key: string, value: string) => {
    const prev = preferences;
    if (savingPreference || prev[key] === value) return;
    setSavingPreference(true);
    setPreferences({ ...prev, [key]: value });
    try {
      await updatePreferences({ [key]: value });
    } catch {
      // 保存失败：回滚到变更前的值，避免界面显示未生效的设置
      setPreferences(prev);
      toast.error("偏好保存失败，已恢复为之前的设置");
    } finally {
      setSavingPreference(false);
    }
  };

  if (!open) return null;

  const retry = () => setReloadNonce((n) => n + 1);

  const renderSource = (m: MemoryEntry) => {
    const entry = sources[m.id];
    if (!entry || entry.state === "loading") {
      return (
        <div className="flex items-center gap-1.5 py-2 text-[11px] text-muted-foreground">
          <Loader2 className="h-3 w-3 animate-spin" />
          正在读取依据…
        </div>
      );
    }
    if (entry.state === "error") {
      return (
        <StateBlock
          compact
          variant="error"
          title="依据加载失败"
          onRetry={() => loadSource(m.id)}
        />
      );
    }
    const data = entry.data;
    if (data.status !== "AVAILABLE") {
      return (
        <p className="py-2 text-[11px] text-muted-foreground">
          {data.summary ?? "暂无可查看的依据"}
        </p>
      );
    }
    const jump = data.docId && data.sourceType ? SOURCE_JUMP_STEP[data.sourceType] : null;
    return (
      <div className="mt-2 space-y-2 rounded-lg border border-border/60 bg-muted/30 p-2.5">
        {data.summary && <p className="text-[11px] font-medium text-foreground/80">{data.summary}</p>}
        {data.items.slice(0, 5).map((item, idx) => (
          <div key={idx} className="space-y-0.5 text-[11px] leading-relaxed text-foreground/70">
            {ITEM_LABELS.map(({ key, label }) =>
              item[key] ? (
                <p key={key} className="break-words">
                  <span className="text-muted-foreground">{label}：</span>
                  {item[key]}
                </p>
              ) : null,
            )}
          </div>
        ))}
        {jump && data.docId && (
          <button
            type="button"
            onClick={() => window.location.assign(sourceJumpHref(data.docId as number, jump.step))}
            className="inline-flex min-h-[32px] max-md:min-h-[44px] items-center gap-1 rounded px-1.5 py-1 text-[11px] font-medium text-primary hover:bg-primary/10 transition-colors"
          >
            前往{jump.label}
            <ArrowRight className="h-3 w-3" />
          </button>
        )}
      </div>
    );
  };

  return (
    <div className="absolute inset-0 z-30 flex flex-col bg-card">
      {/* Header */}
      <div className="flex items-center justify-between px-3 h-12 shrink-0 border-b border-border">
        <div className="flex items-center gap-2 text-sm font-medium">
          <Brain className="h-4 w-4 text-primary" />
          <span>导师记忆</span>
        </div>
        <button
          type="button"
          onClick={onClose}
          aria-label="关闭导师记忆"
          className="flex items-center justify-center h-11 w-11 md:h-8 md:w-8 rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      {/* Tabs */}
      <div className="flex border-b border-border shrink-0" role="tablist">
        {(["memories", "prefs"] as const).map((t) => (
          <button
            key={t}
            type="button"
            role="tab"
            aria-selected={tab === t}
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
        {loadState === "loading" ? (
          <div className="flex items-center justify-center h-full py-10">
            <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
          </div>
        ) : loadState === "error" ? (
          <StateBlock
            variant="error"
            title="加载记忆失败"
            description="网络异常或服务暂时不可用，请稍后重试"
            onRetry={retry}
          />
        ) : tab === "memories" ? (
          memories.length === 0 ? (
            <div className="flex flex-col items-center justify-center h-full gap-2 text-muted-foreground px-6 py-10">
              <Brain className="h-8 w-8 opacity-20" />
              <p className="text-xs">暂无学习记忆</p>
              <p className="text-[11px] text-muted-foreground/50 text-center">
                当你做题、复习闪卡或给反馈后，导师会自动记住你的学习情况
              </p>
            </div>
          ) : (
            <ul className="divide-y divide-border/50">
              {memories.map((m) => {
                const sourceType = evidenceSourceType(m.evidence);
                const expanded = expandedId === m.id;
                return (
                  <li
                    key={m.id}
                    className={`px-3 py-2.5 border-l-2 ${KIND_COLORS[m.kind]?.split(" ")[0]?.replace("bg-", "border-l-") ?? ""}`}
                  >
                    <div className="flex items-start gap-2.5">
                      <span
                        className={`shrink-0 text-[10px] px-1.5 py-0.5 rounded-full border ${KIND_COLORS[m.kind] ?? ""}`}
                      >
                        {KIND_LABELS[m.kind] ?? m.kind}
                      </span>
                      <div className="flex-1 min-w-0">
                        <p className="text-xs text-foreground/80 leading-relaxed">{m.content}</p>
                        <p className="text-[10px] text-muted-foreground/60 mt-0.5">
                          {sourceType ? `来源：${SOURCE_TYPE_LABELS[sourceType]} · ` : ""}
                          {formatMemoryTime(m.createdAt)}
                        </p>
                        <div className="flex items-center gap-1 mt-1 flex-wrap">
                          {sourceType && (
                            <button
                              type="button"
                              onClick={() => toggleSource(m.id)}
                              aria-expanded={expanded}
                              className="inline-flex min-h-[32px] max-md:min-h-[44px] items-center gap-0.5 rounded px-1.5 py-1 text-[11px] text-primary hover:bg-primary/10 transition-colors"
                            >
                              查看依据
                              {expanded ? <ChevronUp className="h-3 w-3" /> : <ChevronDown className="h-3 w-3" />}
                            </button>
                          )}
                          {m.kind === "WEAK" && (
                            <button
                              type="button"
                              onClick={() => removeMemory(m, "mastered")}
                              className="inline-flex min-h-[32px] max-md:min-h-[44px] items-center rounded px-1.5 py-1 text-[11px] text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
                            >
                              我会了
                            </button>
                          )}
                        </div>
                        {expanded && renderSource(m)}
                      </div>
                      <button
                        type="button"
                        onClick={() => removeMemory(m, "delete")}
                        aria-label="删除这条记忆"
                        title="删除此记忆"
                        className="shrink-0 p-1 min-w-[44px] min-h-[44px] flex items-center justify-center rounded text-muted-foreground/40 hover:text-destructive transition-colors"
                      >
                        <Trash2 className="h-3 w-3" />
                      </button>
                    </div>
                  </li>
                );
              })}
            </ul>
          )
        ) : (
          <div className="space-y-4 p-4">
            <div>
              <span className="text-xs font-medium text-foreground/80">回答详细程度</span>
              <div className="flex gap-2 mt-1.5">
                {DETAIL_OPTIONS.map((opt) => (
                  <button
                    key={opt.value}
                    type="button"
                    aria-pressed={preferences.detailLevel === opt.value}
                    disabled={savingPreference}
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
              <span className="text-xs font-medium text-foreground/80">默认教学模式</span>
              <div className="flex gap-2 mt-1.5">
                {MODE_OPTIONS.map((opt) => (
                  <button
                    key={opt.value}
                    type="button"
                    aria-pressed={preferences.defaultMode === opt.value}
                    disabled={savingPreference}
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
      {dialog}
    </div>
  );
}
