"use client";

/**
 * 思维导图管理视图 — Deck 列表 + 导图查看器
 *
 * 支持多份思维导图并存，按章节选中生成不同版本
 */

import { useState, useEffect, useRef, useCallback } from "react";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { GitFork, ArrowLeft, Sparkles, RotateCw, Trash2, Loader2, XCircle } from "lucide-react";
import { toast } from "sonner";
import type { MindMapRecord } from "@/lib/api";
import { listMindMaps, getMindMapDetail, generateMindMapStream, deleteMindMap } from "@/lib/api";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { StateBlock } from "@/components/ui/state-block";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import { MindMapViewer } from "./MindMapViewer";
import type { NodeDataItem } from "./MindMapNodePanel";

function parseNodeData(raw?: string): NodeDataItem[] | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw);
    if (Array.isArray(parsed)) return parsed;
    return null;
  } catch {
    return null;
  }
}

/**
 * 跨挂载共享进行中的生成 AbortController — 切换步骤不中断生成，
 * 重新进入视图后仍可取消。key = mindmap:{docId | s{subjectId}}。
 */
const ACTIVE_MINDMAP_ABORTS = new Map<string, AbortController>();
const mindmapAbortKey = (docId: number | null, subjectId: number | null) =>
  `mindmap:${docId ?? `s${subjectId}`}`;

interface Props {
  docId: number | null;
  /** 学科空间 ID：有值时进入学科模式（跨文档统一图谱），docId 相关能力停用 */
  subjectId?: number | null;
  docStatus?: string | null;
  embedded?: boolean;
  onContextChange?: (hint: string) => void;
  /** 大纲选中的章节上下文（含 ID 和标题） */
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
  generating?: boolean;
  onGeneratingChange?: (v: boolean) => void;
  onGenerated?: () => void;
}

export function MindMapView({ docId, subjectId = null, docStatus, onContextChange, sectionContext, startChunk, endChunk, studyMode, examTrack, generateTrigger, onTriggerConsumed, generating = false, onGeneratingChange, onGenerated }: Props) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const [view, setView] = useState<"list" | "viewer">("list");
  const [mindMaps, setMindMaps] = useState<MindMapRecord[]>([]);
  const [listError, setListError] = useState(false);
  const [currentMap, setCurrentMap] = useState<MindMapRecord | null>(null);
  const [streamingContent, setStreamingContent] = useState<string | null>(null);
  const [streamingError, setStreamingError] = useState<string | null>(null);
  const [streamingProgress, setStreamingProgress] = useState(0);
  const streamingRef = useRef("");
  const abortRef = useRef<AbortController | null>(null);
  const mountedRef = useRef(true);
  const prevCounterRef = useRef<number | undefined>(undefined);

  // Cleanup: 只做本地资源回收。generating 存于 sessionCache，卸载不清 —
  // 后台任务跨步骤/跨挂载状态连续（onDone/onError 无条件回写缓存兜底）。
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      prevCounterRef.current = undefined;
    };
  }, []);

  const isReady = subjectId ? true : docStatus === "COMPLETED";

  // 加载列表
  const reloadList = useCallback(async () => {
    if (!docId && !subjectId) { setMindMaps([]); return; }
    setListError(false);
    try {
      const list = await listMindMaps(docId ?? undefined, subjectId ?? undefined);
      setMindMaps(list);
    } catch { setListError(true); toast.error("加载思维导图列表失败"); }
  }, [docId, subjectId]);

  useEffect(() => { reloadList(); setView("list"); setCurrentMap(null); lastGenerateAtRef.current = 0; }, [docId, subjectId, reloadList]);

  // 生成思维导图（流式）
  const lastGenerateAtRef = useRef(0); // 生成冷却（30s），防双击/多入口叠加
  const handleGenerate = useCallback(() => {
    if (!docId && !subjectId) return;
    if (generating) {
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
    const abortKey = mindmapAbortKey(docId, subjectId);
    abortRef.current = controller;
    ACTIVE_MINDMAP_ABORTS.set(abortKey, controller);
    const timeoutId = setTimeout(() => controller.abort(), 290_000);
    onGeneratingChange?.(true);
    streamingRef.current = "";
    setStreamingContent("");
    setStreamingError(null);
    setStreamingProgress(0);

    generateMindMapStream(docId ?? null, {
      subjectId: subjectId ?? undefined,
      sectionContext: sectionContext || undefined,
      startChunk,
      endChunk,
      studyMode: studyMode || undefined,
      examTrack: examTrack || undefined,
      signal: controller.signal,
      onToken: (token) => {
        if (!mountedRef.current || abortRef.current !== controller) return;
        streamingRef.current += token;
        setStreamingContent(streamingRef.current);
      },
      onProgress: (p) => {
        if (mountedRef.current && abortRef.current === controller) setStreamingProgress(p);
      },
      onDone: async (meta) => {
        clearTimeout(timeoutId);
        if (abortRef.current !== controller) return; // 过期回调
        abortRef.current = null;
        ACTIVE_MINDMAP_ABORTS.delete(abortKey);
        // 缓存层无条件回写 — 跨步骤状态连续性
        onGeneratingChange?.(false);
        onGenerated?.();
        onTriggerConsumed?.(); // 成功消费
        if (!mountedRef.current) return;
        setStreamingContent(null);
        setStreamingError(null);
        setStreamingProgress(0);
        streamingRef.current = "";
        setCurrentMap(meta);
        setView("viewer");
        try {
          await reloadList();
        } catch { /* reloadList 内部已处理 toast */ }
        toast.success("思维导图生成成功");
      },
      onError: (msg) => {
        clearTimeout(timeoutId);
        if (abortRef.current !== controller) return;
        abortRef.current = null;
        ACTIVE_MINDMAP_ABORTS.delete(abortKey);
        onGeneratingChange?.(false);
        if (!mountedRef.current) return;
        setStreamingError(msg || "生成中断");
        onTriggerConsumed?.(); // 失败也消费，避免下次进入重复触发
      },
    });
  }, [docId, subjectId, generating, sectionContext, startChunk, endChunk, reloadList, onGeneratingChange, onTriggerConsumed, studyMode, examTrack, onGenerated]);

  /** 取消生成 — 跨挂载：本实例未启动的生成从注册表取 */
  const cancelGeneration = useCallback(() => {
    const key = mindmapAbortKey(docId, subjectId);
    const controller = abortRef.current ?? ACTIVE_MINDMAP_ABORTS.get(key);
    if (!controller) return;
    controller.abort();
    abortRef.current = null;
    ACTIVE_MINDMAP_ABORTS.delete(key);
    setStreamingContent(null);
    setStreamingError(null);
    streamingRef.current = "";
    onGeneratingChange?.(false);
    onTriggerConsumed?.(); // 取消也消费
    toast.info("已取消生成");
  }, [docId, subjectId, onGeneratingChange, onTriggerConsumed]);

  // 生成任务在本视图卸载期间完成时（缓存 generating 翻转）→ 自动刷新列表
  const prevGeneratingRef = useRef(generating);
  useEffect(() => {
    const was = prevGeneratingRef.current;
    prevGeneratingRef.current = generating;
    if (was && !generating) reloadList();
  }, [generating, reloadList]);

  // 从大纲跳转自动触发
  // 防护: ① 命中即乐观消费（onTriggerConsumed 清除残留 trigger）
  //       ② ts 新鲜度校验(<60s)；历史残留/旧数据无 ts 直接失效
  //       ③ handleGenerate 30s 冷却
  useEffect(() => {
    const t = generateTrigger;
    if (t && t.counter !== prevCounterRef.current && t.type === "mindmap" && Date.now() - (t.ts ?? 0) < 60_000) {
      prevCounterRef.current = t.counter;
      onTriggerConsumed?.();
      handleGenerate();
    } else {
      prevCounterRef.current = t?.counter;
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [generateTrigger?.counter]);

  // 查看指定导图
  const handleView = useCallback(async (deckId: number) => {
    try {
      const data = await getMindMapDetail(deckId);
      setCurrentMap(data);
      setView("viewer");
    } catch {
      toast.error("加载思维导图失败");
    }
  }, []);

  // 删除
  const handleDelete = useCallback(async (e: React.MouseEvent, deckId: number) => {
    e.stopPropagation();
    if (!await confirm({ title: "删除思维导图", description: "确定要删除此思维导图？", confirmLabel: "删除", destructive: true })) return;
    try {
      await deleteMindMap(deckId);
      setMindMaps((prev) => prev.filter((m) => m.deckId !== deckId));
      toast.success("思维导图已删除");
    } catch {
      toast.error("删除失败");
    }
  }, [confirm]);

  // ═══ 查看器模式 ═══
  if (view === "viewer" && currentMap) {
    return (
      <div className="flex flex-col h-full">
        {/* 顶部栏 */}
        <div className="shrink-0 overflow-hidden transition-all duration-300 ease-in-out">
          <div className="flex items-center gap-2 px-4 py-2 border-b bg-muted/20">
            <Button variant="ghost" size="sm" className="h-7 rounded-lg text-xs gap-1.5" onClick={() => { setView("list"); setCurrentMap(null); }}>
              <ArrowLeft className="h-3 w-3" />
              返回列表
            </Button>
            <span className="text-[11px] text-muted-foreground/40">/</span>
            <span className="text-[11px] text-muted-foreground truncate max-w-[200px]">{currentMap.title}</span>
          </div>
        </div>

        {/* 思维导图 — 生成完成从草稿切到成图，淡入弱化跳变 */}
        <div className="flex-1 min-h-0 animate-in fade-in duration-300">
          <MindMapViewer
            markdown={currentMap.content}
            nodeData={parseNodeData(currentMap.nodeData)}
            className="h-full"
            onContextChange={onContextChange}
          />
        </div>
        {confirmDialog}
      </div>
    );
  }

  // ═══ 列表模式 ═══
  return (
    <div className="flex flex-col h-full">
      {/* 顶部工具栏 */}
      <div className="flex items-center justify-between px-6 py-3 border-b bg-muted/20 shrink-0">
        <h2 className="text-sm font-medium text-foreground/80 flex items-center gap-2">
          <GitFork className="h-4 w-4 text-muted-foreground" />
          思维导图
        </h2>
        <div className="flex items-center gap-2">
          {generating ? (
            <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8 border-destructive/30 text-destructive hover:bg-destructive/10" onClick={cancelGeneration}>
              <XCircle className="h-3.5 w-3.5" />
              取消生成
            </Button>
          ) : (
            <Button size="sm" className="rounded-xl gap-1.5 h-8" onClick={handleGenerate} disabled={!isReady || generating}>
              {generating ? <RotateCw className="h-3.5 w-3.5 animate-spin" /> : <Sparkles className="h-3.5 w-3.5" />}
              一键生成
            </Button>
          )}
        </div>
      </div>

      {/* 内容 */}
      <div className="flex-1 overflow-y-auto p-6">
        {generating && streamingContent !== null ? (
          /* 流式生成中 — 实时预览 Markdown */
          <div className="mx-auto max-w-4xl">
            <Card className="rounded-2xl border-border/60 bg-card/95 shadow-sm">
              <CardContent className="p-6 sm:p-8">
                {streamingError ? (
                  <div className="mb-4 flex items-center justify-between rounded-lg bg-destructive/10 px-3 py-2 text-xs text-destructive">
                    <span>{streamingError}</span>
                    <Button size="sm" variant="outline" className="h-6 rounded-md gap-1 text-xs border-destructive/30 text-destructive hover:bg-destructive/10" onClick={handleGenerate}>
                      <RotateCw className="h-3 w-3" />重试
                    </Button>
                  </div>
                ) : (
                  <div className="mb-4 space-y-2">
                    <div className="flex items-center gap-2 text-xs text-primary/70">
                      <RotateCw className="h-3.5 w-3.5 animate-spin" />
                      正在生成思维导图...
                      {streamingProgress > 0 && <span className="text-muted-foreground/50">{streamingProgress}%</span>}
                    </div>
                    <p className="text-[11px] text-muted-foreground/40">下方为结构草稿，完成后自动渲染成图</p>
                    {streamingProgress > 0 && (
                      <div className="h-1 w-full overflow-hidden rounded-full bg-muted/50">
                        <div className="h-full rounded-full bg-primary/50 transition-all duration-300" style={{ width: `${streamingProgress}%` }} />
                      </div>
                    )}
                  </div>
                )}
                <article className="max-w-none">
                  <ReactMarkdown remarkPlugins={[remarkGfm]}>{streamingContent}</ReactMarkdown>
                </article>
              </CardContent>
            </Card>
          </div>
        ) : generating ? (
          <div className="flex flex-col items-center justify-center h-full gap-4 text-muted-foreground">
            <Loader2 className="h-8 w-8 animate-spin text-primary" />
            <div className="text-center space-y-1">
              <p className="text-sm font-medium">AI 正在生成思维导图...</p>
              <p className="text-xs text-muted-foreground/50">正在解析文档结构，提取知识层级</p>
            </div>
          </div>
        ) : listError && mindMaps.length === 0 ? (
          <StateBlock
            variant="error"
            title="思维导图列表加载失败"
            description="网络或服务暂时不可用，已有数据不会丢失。"
            onRetry={reloadList}
          />
        ) : mindMaps.length === 0 ? (
          <div className="flex flex-col items-center justify-center h-full gap-6 text-muted-foreground">
            <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
              <GitFork className="h-7 w-7 text-muted-foreground/40" />
            </div>
            <div className="text-center space-y-1.5">
              <p className="text-sm font-medium">{subjectId ? "暂无学科统一图谱" : "暂无思维导图"}</p>
              <p className="text-xs text-muted-foreground/50 max-w-xs">
                {subjectId
                  ? "AI 将跨学科内全部文档提取知识点，归并成一张统一图谱"
                  : "AI 将自动分析文档结构，生成可交互的思维导图"}
              </p>
            </div>
            <Button onClick={handleGenerate} disabled={!isReady} className="rounded-xl gap-2 h-10">
              <Sparkles className="h-4 w-4" />
              {subjectId ? "生成学科统一图谱" : "一键生成思维导图"}
            </Button>
          </div>
        ) : (
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3 max-w-5xl mx-auto">
            {mindMaps.map((mm) => (
              <Card
                key={mm.deckId}
                className="group relative cursor-pointer rounded-2xl border-border/60 shadow-sm hover:shadow-md hover:border-primary/30 transition-all"
                onClick={() => handleView(mm.deckId)}
              >
                <button
                  type="button"
                  onClick={(e) => handleDelete(e, mm.deckId)}
                  className="absolute top-3 right-3 opacity-0 group-hover:opacity-60 hover:!opacity-100 hover:text-destructive rounded-md p-1 transition-opacity z-10"
                  title="删除此思维导图"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
                <CardContent className="p-5 space-y-2">
                  <div className="flex items-center gap-2">
                    <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-primary/10">
                      <GitFork className="h-4 w-4 text-primary" />
                    </div>
                    <span className="text-[11px] font-medium text-muted-foreground uppercase tracking-wider">MINDMAP</span>
                  </div>
                  <p className="text-sm font-medium text-foreground/85 leading-snug pr-6">{mm.title}</p>
                  <p className="text-[11px] text-muted-foreground/50">
                    {mm.createdAt ? new Date(mm.createdAt).toLocaleString("zh-CN") : ""}
                  </p>
                </CardContent>
              </Card>
            ))}
          </div>
        )}
      </div>
      {confirmDialog}
    </div>
  );
}
