"use client";

import { useEffect, useState, useRef, useMemo } from "react";
import ReactMarkdown, { type Components } from "react-markdown";
import remarkGfm from "remark-gfm";
import rehypeSanitize, { defaultSchema } from "rehype-sanitize";
import { toast } from "sonner";
import { Clipboard, Download, Loader2, MoreHorizontal, NotebookText, Pencil, Save, Sparkles, Trash2, X, XCircle } from "lucide-react";
import { GenerationProgress, NOTE_PHASES } from "@/components/GenerationProgress";
import { GenerationResultCard } from "@/components/GenerationResultCard";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Button } from "@/components/ui/button";
import type { StudyNoteRecord } from "@/lib/api";
import { deleteStudyNote, generateStudyNoteStream, listNoteHistory, updateStudyNote } from "@/lib/api";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { cn } from "@/lib/utils";
import { printNote } from "@/lib/printExport";
import { MermaidDiagram } from "@/components/MermaidDiagram";
import { ChartPlaceholder } from "@/components/ChartPlaceholder";
import { Skeleton } from "@/components/ui/skeleton";
import { StateBlock } from "@/components/ui/state-block";
import { diffLines, type Change } from "diff";

// rehype-sanitize 默认 schema 不保留 code 元素的 class 属性，
// 需要扩展以支持 Mermaid 语言类名检测
const sanitizeSchema = {
  ...defaultSchema,
  attributes: {
    ...defaultSchema.attributes,
    code: [...(defaultSchema.attributes?.code ?? []), "className"],
  },
};

/**
 * 跨挂载共享进行中的生成 AbortController。
 * 切换步骤不中断生成（既有约定），重新进入视图后仍能取消（状态连续性）。
 * key = note:{docId | s{subjectId}}，onDone/onError/取消时清除。
 */
const ACTIVE_NOTE_ABORTS = new Map<string, AbortController>();
const noteAbortKey = (docId: number | null, subjectId: number | null) =>
  `note:${docId ?? `s${subjectId}`}`;

interface Props {
  docId: number | null;
  /** 学科空间 ID：有值时进入学科模式（跨文档综合笔记），docId 相关能力停用 */
  subjectId?: number | null;
  docStatus?: string | null;
  embedded?: boolean;
  onGenerated?: () => void;
  onContextChange?: (hint: string) => void;
  /** 大纲选中的章节 IDs，从 DocumentOutlineView 传入 */
  sectionContext?: string;
  /** 大纲选中章节的 chunk 范围 */
  startChunk?: number;
  endChunk?: number;
  /** 学习模式 UNDERSTAND/EXAM */
  studyMode?: string;
  examTrack?: string;
  /** 大纲触发生成信号，counter 变化时自动触发 */
  generateTrigger?: { type: string; counter: number; ts?: number };
  /** 消费并清除触发信号（生成触发/完成后调用，防止残留导致下次进入误触发） */
  onTriggerConsumed?: () => void;
  /** 生成中状态（持久化在 session cache，跨挂载不丢失） */
  generating?: boolean;
  onGeneratingChange?: (v: boolean) => void;
}

const markdownComponents: Components = {
  h1: ({ children }) => (
    <h1 className="text-2xl font-semibold tracking-tight text-foreground">{children}</h1>
  ),
  h2: ({ children }) => (
    <h2 className="mt-8 border-b border-border/60 pb-2 text-base font-semibold text-foreground/90">{children}</h2>
  ),
  h3: ({ children }) => (
    <h3 className="mt-5 text-sm font-semibold text-foreground/85">{children}</h3>
  ),
  p: ({ children }) => (
    <p className="my-3 text-[15px] leading-7 text-foreground/75">{children}</p>
  ),
  ul: ({ children }) => (
    <ul className="my-3 space-y-2 pl-5 text-sm leading-7 text-foreground/75 list-disc">{children}</ul>
  ),
  ol: ({ children }) => (
    <ol className="my-3 space-y-2 pl-5 text-sm leading-7 text-foreground/75 list-decimal">{children}</ol>
  ),
  li: ({ children }) => <li className="pl-1">{children}</li>,
  strong: ({ children }) => <strong className="font-semibold text-foreground/90">{children}</strong>,
  pre: ({ children }) => {
    const child = children as React.ReactElement<{ className?: string; children?: unknown }> | undefined;
    if (child && typeof child === "object" && "props" in child && typeof child.props?.children === "string") {
      const cls = child.props.className ?? "";
      // Mermaid blocks
      if (cls.includes("language-mermaid")) {
        return <MermaidDiagram code={child.props.children} />;
      }
      // Chart placeholder blocks (chart-timeline, chart-concept, chart-compare, chart-tree)
      const chartMatch = cls.match(/language-(chart-\w+)/);
      if (chartMatch) {
        return <ChartPlaceholder type={chartMatch[1]} description={child.props.children} />;
      }
    }
    return <pre>{children}</pre>;
  },
  code: ({ className, children, ...props }) => {
    const isBlock = className?.includes("language-");
    if (isBlock) {
      // Block code — render as styled code block (mermaid handled by pre above)
      return (
        <code className="block overflow-x-auto rounded-lg bg-muted/60 p-4 text-xs leading-5 text-foreground/85 font-mono" {...props}>
          {children}
        </code>
      );
    }
    return (
      <code className="rounded-md bg-muted px-1.5 py-0.5 text-xs text-foreground/85" {...props}>{children}</code>
    );
  },
  blockquote: ({ children }) => (
    <blockquote className="my-4 border-l-2 border-primary/40 pl-4 text-sm text-muted-foreground">{children}</blockquote>
  ),
  table: ({ children }) => (
    <div className="my-4 overflow-x-auto rounded-lg border border-border/40">
      <table className="w-full text-sm">{children}</table>
    </div>
  ),
  thead: ({ children }) => (
    <thead className="bg-muted/50">{children}</thead>
  ),
  tbody: ({ children }) => <tbody>{children}</tbody>,
  tr: ({ children }) => (
    <tr className="border-b border-border/30 last:border-0">{children}</tr>
  ),
  th: ({ children }) => (
    <th className="px-3 py-2 text-left text-xs font-semibold text-foreground/80 whitespace-nowrap">{children}</th>
  ),
  td: ({ children }) => (
    <td className="px-3 py-2 text-sm text-foreground/75">{children}</td>
  ),
};

export function StudyNoteView({ docId, subjectId = null, docStatus, onGenerated, onContextChange, sectionContext, startChunk, endChunk, studyMode, examTrack, generateTrigger, onTriggerConsumed, generating = false, onGeneratingChange }: Props) {
  const [note, setNote] = useState<StudyNoteRecord | null>(null);
  const [history, setHistory] = useState<StudyNoteRecord[]>([]);
  const [activeVersionIdx, setActiveVersionIdx] = useState(0);
  const [loading, setLoading] = useState(false);
  const [loadError, setLoadError] = useState(false);
  const [reloadToken, setReloadToken] = useState(0);
  const [streamingContent, setStreamingContent] = useState<string | null>(null);
  const [streamingError, setStreamingError] = useState<string | null>(null);
  const streamingContentRef = useRef("");
  const rafIdRef = useRef<number | null>(null);
  const abortRef = useRef<AbortController | null>(null);
  const previewRef = useRef<HTMLDivElement | null>(null);
  const mountedRef = useRef(true);

  // Cleanup: 只做本地资源回收。生成状态（generating）存于 sessionCache，
  // 不在卸载时清除 — 任务在后台继续，跨步骤/跨挂载状态连续由缓存保证。
  // （不 abort 请求的既有约定保持不变，React double-mount 安全：缓存幂等）
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      prevCounterRef.current = undefined;
      if (rafIdRef.current !== null) cancelAnimationFrame(rafIdRef.current);
    };
  }, []);

  // 编辑模式状态
  const [editing, setEditing] = useState(false);
  const [editContent, setEditContent] = useState("");
  const [saving, setSaving] = useState(false);
  const [showDeleteDialog, setShowDeleteDialog] = useState(false);
  const [showResultCard, setShowResultCard] = useState(false);

  const isReady = subjectId ? true : docStatus === "COMPLETED";
  const generatedAt = note?.createdAt ? new Date(note.createdAt).toLocaleString("zh-CN") : "";
  const hasHistory = history.length > 1;

  // T5: 版本 diff
  const [showDiff, setShowDiff] = useState(false);
  const diffChanges = useMemo<Change[]>(() => {
    if (!showDiff || activeVersionIdx === 0 || !history[0]?.content || !note?.content) return [];
    // 对比当前选中版本与最新版本，移除代码块避免干扰
    const stripCode = (s: string) => s.replace(/```[\s\S]*?```/g, "").replace(/`[^`\n]+`/g, "");
    return diffLines(stripCode(history[0].content), stripCode(note.content));
  }, [showDiff, activeVersionIdx, history, note?.content]);

  // T2: 编辑器防抖预览
  const [debouncedContent, setDebouncedContent] = useState(editContent);
  const debounceTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(() => {
    if (!editing) return;
    if (debounceTimerRef.current) clearTimeout(debounceTimerRef.current);
    debounceTimerRef.current = setTimeout(() => setDebouncedContent(editContent), 300);
    return () => { if (debounceTimerRef.current) clearTimeout(debounceTimerRef.current); };
  }, [editContent, editing]);

  useEffect(() => {
    if (note?.title) {
      onContextChange?.(`用户正在阅读学习笔记「${note.title}」`);
    } else {
      onContextChange?.("");
    }
  }, [note?.title, onContextChange]);

  const loadHistory = (list: StudyNoteRecord[]) => {
    setLoadError(false);
    setHistory(list);
    setActiveVersionIdx(0);
    setNote(list[0] ?? null);
  };

  useEffect(() => {
    let cancelled = false;
    const load = async () => {
      if (!docId && !subjectId) {
        if (!cancelled) {
          setNote(null);
          setHistory([]);
        }
        return;
      }
      setLoading(true);
      setLoadError(false);
      try {
        const list = await listNoteHistory(docId ?? undefined, subjectId ?? undefined);
        if (!cancelled) loadHistory(list);
      } catch {
        if (!cancelled) { setLoadError(true); setNote(null); setHistory([]); }
      } finally {
        if (!cancelled) setLoading(false);
      }
    };
    void load();
    return () => { cancelled = true; };
  }, [docId, subjectId, reloadToken]);

  // 实时预览区随内容增长滚到底部（瞬时滚动，避免 smooth 被高频打断）
  useEffect(() => {
    const el = previewRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [streamingContent]);

  // 生成任务在本视图卸载期间完成时（缓存 generating 翻转）→ 自动拉取最新结果
  const prevGeneratingRef = useRef(generating);
  useEffect(() => {
    const was = prevGeneratingRef.current;
    prevGeneratingRef.current = generating;
    if (was && !generating && (docId || subjectId)) {
      listNoteHistory(docId ?? undefined, subjectId ?? undefined)
        .then((list) => { if (mountedRef.current) loadHistory(list); })
        .catch(() => { /* 静默：下次进入会重试 */ });
    }
  }, [generating, docId, subjectId]);

  const lastGenerateAtRef = useRef(0); // 生成冷却（30s），防双击/多入口叠加
  // 切换文档重置生成冷却
  useEffect(() => { lastGenerateAtRef.current = 0; }, [docId, subjectId]);
  const handleGenerate = () => {
    if (!docId && !subjectId) return;
    if (generating) {
      // 跨挂载防重：缓存层 generating 为真（含在别的步骤里触发的生成）时给出明确反馈
      toast.info("正在生成中，请稍候");
      return;
    }
    const now = Date.now();
    if (now - lastGenerateAtRef.current < 30_000) {
      toast.info("生成过于频繁，请稍后再试");
      return;
    }
    lastGenerateAtRef.current = now;
    const controller = new AbortController();
    const abortKey = noteAbortKey(docId, subjectId);
    abortRef.current = controller;
    ACTIVE_NOTE_ABORTS.set(abortKey, controller);
    const timeoutId = setTimeout(() => controller.abort(), 290_000);
    onGeneratingChange?.(true);
    streamingContentRef.current = "";
    setStreamingContent("");
    setStreamingError(null);

    generateStudyNoteStream(docId ?? null, {
      subjectId: subjectId ?? undefined,
      sectionContext: sectionContext || undefined,
      startChunk,
      endChunk,
      studyMode: studyMode || undefined,
      examTrack: examTrack || undefined,
      signal: controller.signal,
      onToken: (token) => {
        if (!mountedRef.current || abortRef.current !== controller) return;
        streamingContentRef.current += token;
        // rAF 合帧：每帧最多一次 setState，长文流式不因逐 token 重渲卡顿
        if (rafIdRef.current === null) {
          rafIdRef.current = requestAnimationFrame(() => {
            rafIdRef.current = null;
            if (mountedRef.current && abortRef.current === controller) {
              setStreamingContent(streamingContentRef.current);
            }
          });
        }
      },
      onProgress: (progress) => {
        if (mountedRef.current && abortRef.current === controller) {
          // 进度仅用于阶段文案（GenerationProgress 自行推进），无需额外 state
          void progress;
        }
      },
      onDone: async () => {
        clearTimeout(timeoutId);
        if (abortRef.current !== controller) return; // 过期回调（新一轮生成已取代）
        abortRef.current = null;
        ACTIVE_NOTE_ABORTS.delete(abortKey);
        // 缓存层无条件回写（父组件 setState 天然安全）— 跨步骤状态连续性的关键
        onGeneratingChange?.(false);
        onGenerated?.();
        onTriggerConsumed?.(); // 成功消费
        if (!mountedRef.current) return; // 视图层更新只对挂载中的实例生效
        setStreamingContent(null);
        setStreamingError(null);
        streamingContentRef.current = "";
        const list = await listNoteHistory(docId ?? undefined, subjectId ?? undefined);
        if (!mountedRef.current) return;
        loadHistory(list);
        setShowResultCard(true);
      },
      onError: (msg) => {
        clearTimeout(timeoutId);
        // 失败/取消不计入 30s 冷却 — 保证错误态的「重新生成」永远可用
        lastGenerateAtRef.current = 0;
        if (abortRef.current !== controller) return;
        abortRef.current = null;
        ACTIVE_NOTE_ABORTS.delete(abortKey);
        onGeneratingChange?.(false);
        if (!mountedRef.current) return;
        setStreamingError(msg || "生成中断");
        onTriggerConsumed?.(); // 失败也消费，避免下次进入重复触发
      },
    });
  };

  // 从大纲页面跳转过来时自动触发生成
  // 防护: ① 命中即乐观消费（onTriggerConsumed 清除残留 trigger）
  //       ② ts 新鲜度校验(<60s)；历史残留/旧数据无 ts 直接失效
  //       ③ handleGenerate 30s 冷却
  const prevCounterRef = useRef<number | undefined>(undefined);
  useEffect(() => {
    const t = generateTrigger;
    if (t && t.counter !== prevCounterRef.current && t.type === "note" && Date.now() - (t.ts ?? 0) < 60_000) {
      prevCounterRef.current = t.counter;
      onTriggerConsumed?.();
      handleGenerate();
    } else {
      prevCounterRef.current = t?.counter;
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [generateTrigger?.counter]);

  const cancelGeneration = () => {
    // 跨挂载取消：本实例未启动的生成（如切换步骤期间触发的）从注册表取
    const key = noteAbortKey(docId, subjectId);
    const controller = abortRef.current ?? ACTIVE_NOTE_ABORTS.get(key);
    if (!controller) return;
    controller.abort();
    abortRef.current = null;
    ACTIVE_NOTE_ABORTS.delete(key);
    setStreamingContent(null);
    setStreamingError(null);
    streamingContentRef.current = "";
    onGeneratingChange?.(false);
    onTriggerConsumed?.(); // 取消也消费
    toast.info("已取消生成");
  };

  const switchVersion = (idx: number) => {
    if (idx >= 0 && idx < history.length) {
      setActiveVersionIdx(idx);
      setNote(history[idx]);
      if (idx === 0) setShowDiff(false);
    }
  };

  const handleCopy = async () => {
    if (!note?.content) return;
    try {
      await navigator.clipboard.writeText(note.content);
    } catch {
      const textarea = document.createElement("textarea");
      textarea.value = note.content;
      textarea.style.position = "fixed";
      textarea.style.opacity = "0";
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand("copy");
      document.body.removeChild(textarea);
    }
    toast.success("已复制 Markdown");
  };

  const handleDownload = () => {
    if (!note?.content) return;
    const blob = new Blob([note.content], { type: "text/markdown;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement("a");
    anchor.href = url;
    anchor.download = `${note.title || "学习笔记"}.md`;
    anchor.click();
    URL.revokeObjectURL(url);
  };

  const handleExportPDF = () => {
    if (!note?.content) return;
    printNote(note.title || "学习笔记", note.content);
  };

  const handleStartEdit = () => {
    if (!note?.content) return;
    setEditContent(note.content);
    setEditing(true);
  };

  const handleCancelEdit = () => {
    setEditing(false);
    setEditContent("");
  };

  const handleSave = async () => {
    if (!note?.id || saving) return;
    setSaving(true);
    try {
      const updated = await updateStudyNote(note.id, { content: editContent });
      setNote(updated);
      setEditing(false);
      setEditContent("");
      toast.success("笔记已保存");
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "保存失败");
    }
    setSaving(false);
  };

  const handleDeleteConfirm = async () => {
    if (!note?.id) return;
    setShowDeleteDialog(false);
    try {
      await deleteStudyNote(note.id);
      toast.success("笔记已删除");
      if (docId || subjectId) {
        const list = await listNoteHistory(docId ?? undefined, subjectId ?? undefined);
        loadHistory(list);
      }
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "删除失败");
    }
  };

  if (!docId && !subjectId) {
    return (
      <div className="flex h-full items-center justify-center">
        <EmptyState title="请先选择文档" description="选择左侧已上传的资料后，可以生成中文学习笔记。" />
      </div>
    );
  }

  if (loading && !streamingContent) {
    // Brief skeleton for initial history fetch
    return (
      <div className="flex h-full flex-col p-6">
        <div className="flex-1 space-y-3">
          <Skeleton className="h-7 w-2/5 rounded-lg" />
          <Skeleton className="h-4 w-full" />
          <Skeleton className="h-4 w-11/12" />
          <Skeleton className="h-4 w-4/5" />
        </div>
      </div>
    );
  }

  // Active SSE streaming — generation progress with phase narrative
  if (loadError && !streamingContent) {
    return (
      <div className="flex h-full items-center justify-center p-6">
        <StateBlock
          variant="error"
          title="笔记加载失败"
          description="网络或服务暂时不可用，已有笔记不会丢失。"
          onRetry={() => setReloadToken((v) => v + 1)}
        />
      </div>
    );
  }

  if (streamingContent !== null && !streamingError) {
    return (
      <GenerationProgress
        phases={NOTE_PHASES}
        title="正在生成学习笔记"
        status="running"
        onCancel={cancelGeneration}
      >
        {/* 实时预览区 — 流式可见，把「等待」变成「观看」 */}
        {streamingContent ? (
          <div className="overflow-hidden rounded-xl border border-border/50 bg-card/70 text-left">
            <div className="flex items-center justify-between border-b border-border/40 px-3 py-1.5 text-[11px] text-muted-foreground/60">
              <span>实时预览</span>
              <span className="tabular-nums">{streamingContent.length} 字</span>
            </div>
            <div ref={previewRef} className="max-h-56 overflow-y-auto px-3 py-2.5">
              <article className="prose prose-sm dark:prose-invert max-w-none text-xs leading-relaxed text-foreground/70">
                <ReactMarkdown remarkPlugins={[remarkGfm]} rehypePlugins={[[rehypeSanitize, sanitizeSchema]]} components={markdownComponents}>
                  {streamingContent}
                </ReactMarkdown>
              </article>
            </div>
          </div>
        ) : null}
      </GenerationProgress>
    );
  }

  // Streaming error
  if (streamingError) {
    return (
      <GenerationProgress
        phases={NOTE_PHASES}
        title="生成学习笔记"
        status="error"
        errorMessage={streamingError}
        onRetry={handleGenerate}
      />
    );
  }

  return (
    <div className="flex h-full flex-col">
      {/* Header — 极简：仅标题 + 三点菜单 */}
      <div className="flex shrink-0 items-center justify-between border-b border-border/40 px-6 py-3">
        <div className="flex items-center gap-2.5 min-w-0">
          <NotebookText className="h-4 w-4 shrink-0 text-muted-foreground/60" />
          <div className="min-w-0">
            <h2 className="text-sm font-medium text-foreground/85 truncate">
              {note?.title ?? "学习笔记"}
            </h2>
            {generatedAt && (
              <p className="text-[11px] text-muted-foreground/50">{generatedAt}</p>
            )}
          </div>
        </div>

        {/* 操作收敛到三点菜单 */}
        {note?.content && !editing && (
          <DropdownMenu>
            <DropdownMenuTrigger className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-border/50 bg-background hover:bg-accent hover:text-accent-foreground transition-all duration-200">
              <MoreHorizontal className="h-4 w-4" />
              <span className="sr-only">更多操作</span>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="w-44">
              <DropdownMenuItem onClick={handleStartEdit}>
                <Pencil className="h-3.5 w-3.5 mr-2" />
                编辑
              </DropdownMenuItem>
              <DropdownMenuItem onClick={handleCopy}>
                <Clipboard className="h-3.5 w-3.5 mr-2" />
                复制 Markdown
              </DropdownMenuItem>
              <DropdownMenuSeparator />
              <DropdownMenuItem onClick={handleDownload}>
                <Download className="h-3.5 w-3.5 mr-2" />
                导出 Markdown
              </DropdownMenuItem>
              <DropdownMenuItem onClick={handleExportPDF}>
                <Download className="h-3.5 w-3.5 mr-2" />
                导出 PDF
              </DropdownMenuItem>
              <DropdownMenuSeparator />
              <DropdownMenuItem onClick={() => setShowDeleteDialog(true)} variant="destructive">
                <Trash2 className="h-3.5 w-3.5 mr-2" />
                删除笔记
              </DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        )}

        {editing && (
          <div className="flex items-center gap-2">
            <Button size="sm" variant="outline" className="h-9 rounded-xl gap-1.5" onClick={handleCancelEdit}>
              <X className="h-3.5 w-3.5" />
              取消
            </Button>
            <Button size="sm" className="h-9 rounded-xl gap-1.5" onClick={handleSave} disabled={saving}>
              <Save className="h-3.5 w-3.5" />
              {saving ? "保存中..." : "保存"}
            </Button>
          </div>
        )}
      </div>

      {/* Version history tabs */}
      {hasHistory && (
        <div className="shrink-0 flex items-center gap-1 px-6 pt-2 pb-1 overflow-x-auto" role="tablist" aria-label="笔记版本历史">
          {history.map((h, i) => (
            <button
              key={h.id ?? i}
              role="tab"
              aria-selected={i === activeVersionIdx}
              onClick={() => switchVersion(i)}
              className={cn(
                "text-[11px] rounded-md px-2 py-0.5 transition-all",
                i === activeVersionIdx
                  ? "bg-primary/10 text-primary font-medium"
                  : "text-muted-foreground/60 hover:text-muted-foreground hover:bg-muted/30",
              )}
            >
              {i === 0 ? "最新" : `v${history.length - i}`}
            </button>
          ))}
          {activeVersionIdx > 0 && (
            <button
              onClick={() => setShowDiff(!showDiff)}
              className={cn(
                "text-[11px] rounded-md px-2 py-0.5 transition-all ml-1",
                showDiff ? "bg-primary/10 text-primary font-medium" : "text-muted-foreground/60 hover:text-muted-foreground hover:bg-muted/30",
              )}
            >
              {showDiff ? "隐藏变更" : "查看变更"}
            </button>
          )}
        </div>
      )}

      {/* Diff view */}
      {showDiff && diffChanges.length > 0 && (
        <div className="shrink-0 mx-6 mb-2 max-h-[30vh] overflow-y-auto rounded-xl border border-border/40 bg-muted/10 p-4 text-xs font-mono leading-6">
          {diffChanges.map((part, i) => {
            const lines = part.value.replace(/\n$/, "").split("\n");
            return lines.map((line, j) => (
              <div
                key={`${i}-${j}`}
                className={cn(
                  "px-2 -mx-2",
                  part.added && "bg-teal-500/10 text-teal-700 dark:text-teal-400",
                  part.removed && "bg-red-500/10 text-red-700 dark:text-red-400 line-through",
                  !part.added && !part.removed && "text-muted-foreground/60",
                )}
              >
                <span className="inline-block w-4 text-muted-foreground/30 select-none mr-2">
                  {part.added ? "+" : part.removed ? "-" : " "}
                </span>
                {line || " "}
              </div>
            ));
          })}
        </div>
      )}

      {/* Content area — 全宽阅读，无侧栏 */}
      <div className="flex-1 overflow-y-auto">
        {/* Generation result card */}
        {showResultCard && note?.content && (
          <div className="px-6 pt-4 mb-4">
            <GenerationResultCard
              title="笔记已生成"
              stats={[
                { label: "版本数", value: String(history.length) },
                { label: "生成时间", value: generatedAt.split(" ").pop() ?? "刚刚" },
              ]}
              ctaLabel="开始阅读笔记"
              onCta={() => setShowResultCard(false)}
              onRegenerate={handleGenerate}
              onEdit={() => { setEditContent(note.content); setEditing(true); setShowResultCard(false); }}
            />
          </div>
        )}

        {!isReady ? (
          <EmptyState title="文档仍在处理中" description="向量化完成后才能基于文档内容生成学习笔记。" />
        ) : !note?.content ? (
          <EmptyState title="尚无学习笔记" description="一键生成后，系统会提炼中文概述、核心知识点、易混淆点和复习问题。" onGenerate={handleGenerate} generating={generating} onCancelGeneration={cancelGeneration} />
        ) : editing ? (
          /* 分栏编辑器 — 移动端上下、桌面端左右 */
          <div className="grid grid-cols-1 lg:grid-cols-2 gap-0 lg:gap-0 h-full">
            <div className="border-r-0 lg:border-r border-border/40 bg-muted/10">
              <div className="px-6 sm:px-8 py-3 border-b border-border/30">
                <p className="text-xs font-medium text-muted-foreground/60">编辑</p>
              </div>
              <textarea
                value={editContent}
                onChange={(e) => setEditContent(e.target.value)}
                className="w-full h-full min-h-[50vh] lg:min-h-0 bg-transparent px-6 sm:px-8 py-4 text-sm leading-7 text-foreground/85 outline-none resize-none font-mono"
                spellCheck={false}
                aria-label="编辑笔记内容"
                placeholder="在此编辑 Markdown 笔记内容..."
              />
            </div>
            <div className="bg-[--surface-paper] dark:bg-background">
              <div className="px-6 sm:px-8 py-3 border-b border-border/30">
                <p className="text-xs font-medium text-muted-foreground/60">预览</p>
              </div>
              <div className="px-6 sm:px-8 py-4 overflow-y-auto">
                <article className="max-w-3xl mx-auto">
                  <ReactMarkdown remarkPlugins={[remarkGfm]} rehypePlugins={[[rehypeSanitize, sanitizeSchema]]} components={markdownComponents}>
                    {debouncedContent}
                  </ReactMarkdown>
                </article>
              </div>
            </div>
          </div>
        ) : (
          <div className="bg-[--surface-paper] dark:bg-background min-h-full">
            <article className="max-w-3xl mx-auto px-6 sm:px-12 py-8 sm:py-12 animate-fade-in-up">
              <ReactMarkdown remarkPlugins={[remarkGfm]} rehypePlugins={[[rehypeSanitize, sanitizeSchema]]} components={markdownComponents}>
                {note.content}
              </ReactMarkdown>
            </article>
          </div>
        )}
      </div>

      <AlertDialog open={showDeleteDialog} onOpenChange={setShowDeleteDialog}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>删除笔记</AlertDialogTitle>
            <AlertDialogDescription>确定删除该笔记？删除后无法恢复。</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>取消</AlertDialogCancel>
            <AlertDialogAction onClick={handleDeleteConfirm} className="bg-destructive text-destructive-foreground hover:bg-destructive/90">
              确认删除
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}

function EmptyState({
  title,
  description,
  onGenerate,
  generating,
  onCancelGeneration,
}: {
  title: string;
  description: string;
  onGenerate?: () => void;
  generating?: boolean;
  onCancelGeneration?: () => void;
}) {
  return (
    <div className="flex h-full flex-col items-center justify-center gap-5 text-center text-muted-foreground bg-[--surface-paper] dark:bg-background">
      <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
        <NotebookText className="h-7 w-7 text-muted-foreground/45" />
      </div>
      <div className="space-y-1.5">
        <p className="text-sm font-medium text-foreground/75">{title}</p>
        <p className="max-w-sm text-xs leading-6 text-muted-foreground/60">{description}</p>
      </div>
      {onGenerate && generating && onCancelGeneration && (
        <div className="flex flex-col items-center gap-3">
          <Loader2 className="h-8 w-8 animate-spin text-primary" />
          <div className="text-center space-y-1">
            <p className="text-sm font-medium text-foreground/80">AI 正在生成学习笔记...</p>
            <p className="text-xs text-muted-foreground/50">正在提炼文档概述、核心知识点和复习问题</p>
          </div>
          <Button variant="outline" onClick={onCancelGeneration} className="h-10 rounded-xl gap-2 border-destructive/30 text-destructive hover:bg-destructive/10">
            <XCircle className="h-4 w-4" />取消生成
          </Button>
        </div>
      )}
      {onGenerate && !generating && (
        <Button onClick={onGenerate} className="h-10 rounded-xl gap-2">
          <Sparkles className="h-4 w-4" />
          一键生成学习笔记
        </Button>
      )}
    </div>
  );
}
