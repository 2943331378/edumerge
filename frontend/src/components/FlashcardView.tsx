"use client";

/**
 * 学习卡片组件 — 分层治理与生命周期管理
 *
 * 架构设计遵循数据素质要求:
 * - 分层组织: Deck(组) → Flashcard(卡片), 实现学习资源的层级化管理
 * - 生命周期: 创建(一键生成) → 使用(翻转学习) → 归档/删除
 * - 可追溯性: 每张卡片记录 sourceSegment, 可溯源至原始文档片段
 * - 数据治理: 通过 deck_id 外键实现卡片与组的关联, 支持批量删除与分组查询
 */

import { useState, useEffect, useRef, useCallback } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { ExportBottomSheet } from "@/components/ui/export-bottom-sheet";
import { Sparkles, Layers, RotateCw, ChevronLeft, ChevronRight, ChevronDown, ArrowLeft, Trash2, Sparkle, Pencil, X, Download, Shuffle, Star, Lightbulb, Loader2 } from "lucide-react";
import { GenerationProgress, FLASHCARD_PHASES } from "@/components/GenerationProgress";
import { GenerationResultCard } from "@/components/GenerationResultCard";
import { StateBlock } from "@/components/ui/state-block";
import type { DeckRecord, FlashcardItem } from "@/lib/api";
import { listDecks, listFlashcardsByDeck, generateFlashcards as generateApi, deleteDeck, updateFlashcard, deleteFlashcard, reviewFlashcard, listDueFlashcards, toggleFlashcardImportant } from "@/lib/api";
import { toast } from "sonner";
import { saveProgress, loadProgress, clearProgress, flashcardProgressKey } from "@/lib/progressStorage";
import { printFlashcards } from "@/lib/printExport";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { track } from "@/lib/analytics";
import { queryKeys } from "@/lib/queryKeys";

interface Props {
  docId: number | null;
  docUuid: string | null;
  sessionId: number | null;
  /** 学科空间 ID：有值时进入学科模式（跨文档卡组），docId 相关能力停用 */
  subjectId?: number | null;
  /** 学科模式下文档名映射（deck 分组标题用） */
  docNameMap?: Record<number, string>;
  onGenerated?: () => void;
  onContextChange?: (hint: string) => void;
  embedded?: boolean;
  /** 大纲选中的章节上下文（含 ID 和标题） */
  sectionContext?: string;
  /** 大纲选中章节的 chunk 范围 */
  startChunk?: number;
  endChunk?: number;
  /** 大纲触发生成信号，counter 变化时自动触发 */
  generateTrigger?: { type: string; counter: number; ts?: number };
  /** 消费并清除触发信号（生成触发/完成后调用，防止残留导致下次进入误触发） */
  onTriggerConsumed?: () => void;
  generating?: boolean;
  onGeneratingChange?: (v: boolean) => void;
}

/** 判断 deck 是否在 24h 内新建 */
function isNewDeck(createdAt: string): boolean {
  return Date.now() - new Date(createdAt).getTime() < 24 * 60 * 60 * 1000;
}

/**
 * 分层答案: 提取核心答案（首句）与详细解释
 * - 短答案 (≤100 字纯文本): 不分层, 全部显示
 * - 长答案: 按句号/换行/100字截断, 分为核心答案 + 详情
 */
function splitAnswer(answer: string): { core: string; detail: string; isShort: boolean } {
  // 去除 markdown 标记后计算纯文本长度
  const plain = answer.replace(/[#*_`~\[\]()]/g, "").replace(/\n+/g, " ").trim();
  if (plain.length <= 100) {
    return { core: answer, detail: "", isShort: true };
  }

  // 1) 按第一个句末标点 (后跟空白/换行) 切分
  const sentMatch = answer.match(/^([\s\S]+?[.!?。！？])[\s\n]/);
  if (sentMatch && sentMatch[1].length >= 10 && sentMatch[1].length <= 300) {
    return { core: sentMatch[1], detail: answer.slice(sentMatch[1].length).replace(/^\s+/, ""), isShort: false };
  }

  // 2) 按第一个换行切分
  const nlIdx = answer.indexOf("\n");
  if (nlIdx >= 10 && nlIdx <= 200) {
    return { core: answer.slice(0, nlIdx), detail: answer.slice(nlIdx + 1), isShort: false };
  }

  // 3) 按约 100 纯文本字符截断, 对齐词边界
  let plainCount = 0;
  let pos = answer.length;
  for (let i = 0; i < answer.length; i++) {
    if (!/[#*_`~\[\]()]/.test(answer[i])) plainCount++;
    if (plainCount >= 100) { pos = i + 1; break; }
  }
  const nearSpace = answer.lastIndexOf(" ", pos);
  if (nearSpace > pos * 0.6) pos = nearSpace;
  return { core: answer.slice(0, pos), detail: answer.slice(pos).trimStart(), isShort: false };
}

export function FlashcardView({ docId, docUuid, sessionId, subjectId = null, docNameMap, onGenerated, onContextChange, sectionContext, startChunk, endChunk, generateTrigger, onTriggerConsumed, generating = false, onGeneratingChange }: Props) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const queryClient = useQueryClient();
  const [view, setView] = useState<"decks" | "preview" | "cards">("decks");
  const decksKey = queryKeys.decks("FLASHCARD", docId, subjectId);
  const {
    data: decks = [],
    isLoading: decksLoading,
    isError: decksError,
    refetch,
  } = useQuery({
    queryKey: decksKey,
    queryFn: () => listDecks(docId ?? undefined, "FLASHCARD", subjectId ?? undefined, !!subjectId),
    enabled: !!(docId || subjectId),
  });
  const reloadDecks = useCallback(() => {
    void refetch();
  }, [refetch]);
  const [cards, setCards] = useState<FlashcardItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [isGenerating, setIsGenerating] = useState(false);
  const [showResultCard, setShowResultCard] = useState(false);
  const [resultStats, setResultStats] = useState<{ cardCount: number; deckCount: number } | null>(null);
  const [currentDeck, setCurrentDeck] = useState<DeckRecord | null>(null);
  const [currentIdx, setCurrentIdx] = useState(0);
  const [flipped, setFlipped] = useState(false);
  const [navCollapsed, setNavCollapsed] = useState(true);

  const [editForm, setEditForm] = useState({ question: "", answer: "", explanation: "" });
  const [editingCardId, setEditingCardId] = useState<number | null>(null);
  const [saving, setSaving] = useState(false);
  const [selfAssessed, setSelfAssessed] = useState(false);
  const [shuffled, setShuffled] = useState(false);
  const [dueCount, setDueCount] = useState(0);
  const [showExportSheet, setShowExportSheet] = useState(false);
  const [showImportantOnly, setShowImportantOnly] = useState(false);
  const [expanded, setExpanded] = useState(false);
  const abortRef = useRef<AbortController | null>(null);
  const generatingRef = useRef(false);
  const mountedRef = useRef(true);
  const prevCounterRef = useRef<number | undefined>(undefined);
  // 异步请求竞态保护: 请求序号，仅最新请求的响应可写 state
  const deckReqSeqRef = useRef(0);

  // 移动端滑动手势: 左滑下一张 / 右滑上一张 (阈值 60px, 横向分量需显著大于纵向)
  const touchStartRef = useRef<{ x: number; y: number } | null>(null);
  const swipedRef = useRef(false);
  const handleCardPointerDown = (e: React.PointerEvent) => {
    touchStartRef.current = { x: e.clientX, y: e.clientY };
  };
  const handleCardPointerUp = (e: React.PointerEvent) => {
    if (!touchStartRef.current) return;
    const dx = e.clientX - touchStartRef.current.x;
    const dy = e.clientY - touchStartRef.current.y;
    touchStartRef.current = null;
    if (Math.abs(dx) < 60 || Math.abs(dx) < Math.abs(dy) * 1.5) return;
    swipedRef.current = true;
    if (dx < 0) {
      if (currentIdx < displayCards.length - 1) goTo(currentIdx + 1);
    } else if (currentIdx > 0) {
      goTo(currentIdx - 1);
    }
  };

  // Cleanup: 只做本地资源回收。generating 存于 sessionCache，卸载不清 —
  // 后台任务跨步骤/跨挂载状态连续（onDone/onError 无条件回写缓存兜底）。
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      prevCounterRef.current = undefined;
      generatingRef.current = false;
    };
  }, []);

  /** Fisher-Yates 洗牌算法 */
  const shuffleArray = useCallback((arr: FlashcardItem[]) => {
    const copy = [...arr];
    for (let i = copy.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [copy[i], copy[j]] = [copy[j], copy[i]];
    }
    return copy;
  }, []);

  /** 洗牌后的卡片数组（未洗牌时返回原始数组） */
  const shuffledRef = useRef<FlashcardItem[]>([]);
  const displayCards = shuffled ? shuffledRef.current : cards;

  const handleExportCSV = async () => {
    let exportCards = cards;
    if (exportCards.length === 0 && decks.length > 0) {
      // 未进入具体卡片组时，加载第一个有卡片的组
      for (const deck of decks) {
        try {
          const d = await listFlashcardsByDeck(deck.id);
          if (d.length > 0) { exportCards = d; break; }
        } catch { /* skip */ }
      }
    }
    if (exportCards.length === 0) { toast.info("暂无卡片可导出"); return; }
    const escapeCSV = (s: string) => `"${s.replace(/"/g, '""')}"`;
    const header = "问题,答案,解析";
    const rows = exportCards.map((c) => [escapeCSV(c.question), escapeCSV(c.answer), escapeCSV(c.explanation ?? "")].join(","));
    const csv = "﻿" + [header, ...rows].join("\n");
    const blob = new Blob([csv], { type: "text/csv;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `闪卡_${currentDeck?.title ?? "导出"}_${new Date().toISOString().slice(0, 10)}.csv`;
    a.click();
    // 延迟 revoke，避免部分浏览器（Safari/旧 Firefox）下载失败
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast.success("已导出 CSV");
  };

  const handleExportPDF = async (layout: "side-by-side" | "anki") => {
    let exportCards = cards;
    if (exportCards.length === 0 && decks.length > 0) {
      for (const deck of decks) {
        try {
          const d = await listFlashcardsByDeck(deck.id);
          if (d.length > 0) { exportCards = d; break; }
        } catch { /* skip */ }
      }
    }
    if (exportCards.length === 0) { toast.info("暂无卡片可导出"); return; }
    const title = currentDeck?.title ?? "学习卡片";
    printFlashcards(
      title,
      exportCards.map((c) => ({ question: c.question, answer: c.answer, explanation: c.explanation ?? undefined })),
      layout,
    );
    setShowExportSheet(false);
  };

  const cancelGeneration = () => {
    // 只有本实例发起的任务才可取消：跨挂载任务由发起方持 AbortController
    if (!abortRef.current && !isGenerating) return;
    if (abortRef.current) {
      abortRef.current.abort();
      abortRef.current = null;
    }
    setLoading(false);
    setIsGenerating(false);
    onGeneratingChange?.(false);
    toast.info("已取消生成");
  };

  const toggleShuffle = () => {
    if (!shuffled) {
      shuffledRef.current = shuffleArray(cards);
      setShuffled(true);
    } else {
      setShuffled(false);
    }
    setCurrentIdx(0);
    setFlipped(false);
    setSelfAssessed(false);
    setExpanded(false);
  };

  // SM-2 自评处理（selfAssessedRef 同步锁，防双击并发重复提交）
  // 反馈规范：自评成功由「按钮行切换为下一张」就地反馈，不弹 toast（高频操作）
  const selfAssessedRef = useRef(false);
  const handleSelfAssess = useCallback(async (quality: number) => {
    const c = displayCards[currentIdx];
    if (!c || selfAssessed || selfAssessedRef.current) return;
    selfAssessedRef.current = true;
    setSelfAssessed(true);
    try {
      await reviewFlashcard(c.id, quality);
      track({ type: "review_flashcard", docId: docId ?? 0, quality });
    } catch {
      toast.error("保存复习记录失败");
      setSelfAssessed(false);
    } finally {
      selfAssessedRef.current = false;
    }
  }, [displayCards, currentIdx, selfAssessed, docId]);

  // 切换卡片重要标记（洗牌模式下同步更新 shuffledRef，修复 UI 不同步）
  const handleToggleImportant = async (cardId: number) => {
    try {
      const updated = await toggleFlashcardImportant(cardId);
      setCards((prev) => prev.map((c) => c.id === cardId ? { ...c, isImportant: updated.isImportant } : c));
      if (shuffledRef.current.length > 0) {
        shuffledRef.current = shuffledRef.current.map((c) =>
          c.id === cardId ? { ...c, isImportant: updated.isImportant } : c,
        );
      }
      toast.success(updated.isImportant ? "已标记为重要" : "已取消重要标记");
    } catch {
      toast.error("操作失败");
    }
  };

  // 加载到期复习数量（学科模式 = 学科内全部文档合并）
  useEffect(() => {
    if ((!docId && !subjectId) || view !== "decks") return;
    listDueFlashcards(docId ?? 0, subjectId ?? undefined).then((due) => setDueCount(due.length)).catch(() => {});
  }, [docId, subjectId, view]);

  const goTo = useCallback((i: number) => {
    setFlipped(false);
    setSelfAssessed(false);
    setExpanded(false);
    setCurrentIdx(Math.max(0, Math.min(i, displayCards.length - 1)));
  }, [displayCards.length]);

  // 键盘快捷键: Space 翻转, ←→ 切换, 1-4 自评 (仅在 cards 视图)
  // 必须在条件 return 之前调用，遵守 React Hooks 规则
  const handleCardKeyboard = useCallback((e: KeyboardEvent) => {
    if (view !== "cards") return;
    const target = e.target as HTMLElement;
    if (target.tagName === "INPUT" || target.tagName === "TEXTAREA" || target.isContentEditable) return;

    switch (e.key) {
      case " ":
      case "Enter":
        e.preventDefault();
        setFlipped((v) => !v);
        break;
      case "ArrowLeft":
        e.preventDefault();
        goTo(currentIdx - 1);
        break;
      case "ArrowRight":
        e.preventDefault();
        goTo(currentIdx + 1);
        break;
      case "1":
      case "2":
      case "3":
      case "4":
        if (flipped) {
          e.preventDefault();
          handleSelfAssess(parseInt(e.key, 10));
        }
        break;
    }
  }, [view, currentIdx, flipped, goTo, handleSelfAssess]);

  useEffect(() => {
    window.addEventListener("keydown", handleCardKeyboard);
    return () => window.removeEventListener("keydown", handleCardKeyboard);
  }, [handleCardKeyboard]);

  // 翻回正面时收起详情展开状态
  useEffect(() => {
    if (!flipped) setExpanded(false);
  }, [flipped]);

  // Report current card context to parent for chat context injection
  useEffect(() => {
    if (view === "cards" && displayCards[currentIdx]) {
      const card = displayCards[currentIdx];
      const side = flipped ? "答案" : "问题";
      onContextChange?.(`用户在复习闪卡第${currentIdx + 1}/${displayCards.length}张（${side}面）: "${card.question}"`);
    } else if (view === "decks") {
      onContextChange?.("");
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, currentIdx, flipped, displayCards.length, onContextChange]);

  // Persist flashcard position to localStorage on navigation
  // 到期复习(id=-1)不写进度 — 避免跨文档共用 key 互相覆盖
  useEffect(() => {
    if (view === "cards" && currentDeck && currentDeck.id !== -1) {
      saveProgress(flashcardProgressKey(currentDeck.id), {
        idx: currentIdx,
        flipped,
        count: displayCards.length,
      });
    }
  }, [view, currentDeck, currentIdx, flipped, displayCards.length]);

  // docId 变化时自动重载 deck 列表并回到列表视图；
  // 同时重置全部学习状态，防止切换文档后残留上一个文档的数据
  useEffect(() => {
    setView("decks");
    setCards([]);
    setCurrentDeck(null);
    setCurrentIdx(0);
    setFlipped(false);
    setSelfAssessed(false);
    setExpanded(false);
    setShuffled(false);
    shuffledRef.current = [];
    setEditingCardId(null);
    setShowResultCard(false);
    lastGenerateAtRef.current = 0; // 切换文档重置生成冷却
  }, [docId, subjectId]);

  const enterDeck = async (deck: DeckRecord) => {
    const seq = ++deckReqSeqRef.current;
    setCurrentDeck(deck);
    setLoading(true);
    try {
      const loaded = await listFlashcardsByDeck(deck.id, showImportantOnly || undefined);
      if (seq !== deckReqSeqRef.current) return; // 竞态保护
      setCards(loaded);
      setShuffled(false);

      // Restore saved position from localStorage
      const key = flashcardProgressKey(deck.id);
      const saved = loadProgress<{ idx: number; flipped: boolean; count: number }>(key);
      if (saved && saved.count === loaded.length && saved.idx >= 0 && saved.idx < loaded.length) {
        setCurrentIdx(saved.idx);
        setFlipped(saved.flipped);
      } else {
        // Invalid or missing — clear stale entry and start fresh
        if (saved) clearProgress(key);
        setCurrentIdx(0);
        setFlipped(false);
      }

      setView("cards");
    } catch { toast.error("加载卡片失败"); }
    setLoading(false);
  };

  // Re-fetch cards when showImportantOnly changes while already viewing a deck
  useEffect(() => {
    if (view !== "cards" || !currentDeck || currentDeck.id === -1) return;
    listFlashcardsByDeck(currentDeck.id, showImportantOnly || undefined)
      .then((loaded) => {
        setCards(loaded);
        setCurrentIdx(0);
        setFlipped(false);
        setSelfAssessed(false);
        setShuffled(false);
      })
      .catch(() => toast.error("加载卡片失败"));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [showImportantOnly]);

  /** 生成后进入预览模式 */
  const lastGenerateAtRef = useRef(0); // 生成冷却（30s），防双击/多入口叠加
  const handleGenerate = async () => {
    if (!sessionId && !subjectId) return;
    if (generating || generatingRef.current) {
      // 跨挂载防重：生成进行中（含在别的步骤里触发的）时给出明确反馈而非静默无响应
      toast.info("正在生成中，请稍候");
      return;
    }
    const now = Date.now();
    if (now - lastGenerateAtRef.current < 30_000) {
      toast.info("生成过于频繁，请稍后再试");
      return;
    }
    lastGenerateAtRef.current = now;
    if (!docId && !subjectId) { toast.error("文档尚未处理完成，请稍后再试"); return; }
    generatingRef.current = true;
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    setIsGenerating(true);
    onGeneratingChange?.(true);
    try {
      if (subjectId) {
        await generateApi(undefined, undefined, undefined, controller.signal, undefined, undefined, undefined, subjectId);
      } else {
        await generateApi(docId ?? undefined, docUuid ?? undefined, sessionId ?? undefined, controller.signal, sectionContext || undefined, startChunk, endChunk);
      }
      if (abortRef.current !== controller) return; // 过期回调（新一轮生成已取代）
      onGenerated?.(); // 缓存层：completedSteps 更新（跨挂载仍生效）
      if (!mountedRef.current) return; // 视图层更新只对挂载中的实例生效
      const fresh = await listDecks(docId ?? undefined, "FLASHCARD", subjectId ?? undefined, !!subjectId);
      if (!mountedRef.current || abortRef.current !== controller) return;
      queryClient.setQueryData<DeckRecord[]>(decksKey, fresh);
      let totalCards = 0;
      if (fresh.length > 0) {
        setCurrentDeck(fresh[0]);
        const loaded = await listFlashcardsByDeck(fresh[0].id);
        setCards(loaded);
        totalCards = loaded.length;
      }
      setResultStats({ cardCount: totalCards, deckCount: fresh.length });
      setShowResultCard(true);
    } catch (err) {
      if (abortRef.current === controller && (err as Error).name !== "AbortError") {
        toast.error("卡片生成失败");
      }
    } finally {
      generatingRef.current = false;
      onTriggerConsumed?.(); // 无论成功/失败/取消都消费，杜绝残留
    }
    if (abortRef.current === controller) {
      abortRef.current = null;
      onGeneratingChange?.(false); // 缓存层无条件回写 — 跨挂载状态连续性
      if (mountedRef.current) {
        setLoading(false);
        setIsGenerating(false);
      }
    }
  };

  // 从大纲页面跳转过来时自动触发生成
  // 防护: ① 命中即乐观消费（onTriggerConsumed 清除残留 trigger）
  //       ② ts 新鲜度校验（<60s 视为有效；历史残留/旧数据无 ts 直接失效）
  //       ③ handleGenerate 内 30s 冷却
  useEffect(() => {
    const t = generateTrigger;
    if (t && t.counter !== prevCounterRef.current && t.type === "flashcard" && Date.now() - (t.ts ?? 0) < 60_000) {
      prevCounterRef.current = t.counter;
      onTriggerConsumed?.();
      handleGenerate();
    } else {
      prevCounterRef.current = t?.counter;
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [generateTrigger?.counter]);

  // 生成任务在本视图卸载期间完成时（缓存 generating 翻转）→ 自动刷新卡组列表
  const prevGeneratingRef = useRef(generating);
  useEffect(() => {
    const was = prevGeneratingRef.current;
    prevGeneratingRef.current = generating;
    if (was && !generating) reloadDecks();
  }, [generating, reloadDecks]);

  const handleDeleteDeck = async (e: React.MouseEvent, deckId: number) => {
    e.stopPropagation();
    if (!await confirm({ title: "删除卡片组", description: "确定删除该卡片组？组内所有卡片将被删除且无法恢复。", confirmLabel: "删除", destructive: true })) return;
    try {
      await deleteDeck(deckId);
      queryClient.setQueryData<DeckRecord[]>(decksKey, (prev) => prev?.filter((d) => d.id !== deckId));
      toast.success("卡片组已删除");
    } catch { toast.error("删除失败"); }
  };

  // ═══════════════ Deck 列表视图 ═══════════════
  if (view === "decks") {
    return (
      <div className="flex flex-col h-full">
        {/* 顶部工具栏 */}
        <div className="flex items-center justify-between px-3 sm:px-6 py-2 sm:py-3 border-b bg-muted/20 shrink-0">
          <h2 className="text-xs sm:text-sm font-medium text-foreground/80 flex items-center gap-1.5 sm:gap-2">
            <Layers className="h-3.5 w-3.5 sm:h-4 sm:w-4 text-muted-foreground" />
            学习卡片组
          </h2>
          <div className="flex items-center gap-1.5 sm:gap-2">
            {dueCount > 0 && (
              <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8 border-amber-200 dark:border-amber-800 text-amber-700 dark:text-amber-300 hover:bg-amber-50 dark:hover:bg-amber-950/30" onClick={async () => {
                if (!docId && !subjectId) return;
                try {
                  const due = await listDueFlashcards(docId ?? 0, subjectId ?? undefined);
                  if (due.length === 0) { toast.info("暂无到期卡片"); return; }
                  setCards(due);
                  setCurrentIdx(0);
                  setFlipped(false);
                  setSelfAssessed(false);
                  setCurrentDeck({ id: -1, docId: docId ?? null, subjectId: subjectId ?? null, title: subjectId ? "学科到期复习" : "到期复习", type: "FLASHCARD", createdAt: new Date().toISOString() });
                  setView("cards");
                } catch { toast.error("加载失败"); }
              }}>
                <RotateCw className="h-3.5 w-3.5" />
                到期复习 ({dueCount})
              </Button>
            )}
            <Button
              size="sm"
              variant={showImportantOnly ? "default" : "outline"}
              className={`rounded-xl gap-1.5 h-8 ${showImportantOnly ? "bg-amber-500 hover:bg-amber-600 text-white" : "border-amber-200 dark:border-amber-800 text-amber-600 dark:text-amber-400 hover:bg-amber-50 dark:hover:bg-amber-950/30"}`}
              onClick={() => setShowImportantOnly((v) => !v)}
            >
              <Star className={`h-3.5 w-3.5 ${showImportantOnly ? "fill-current" : ""}`} />
              {showImportantOnly ? "显示全部" : "仅看重要"}
            </Button>
            {(cards.length > 0 || decks.length > 0) && (
              <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8" onClick={() => setShowExportSheet(true)}>
                <Download className="h-3.5 w-3.5" />
                导出
              </Button>
            )}
            {generating || isGenerating ? (
              /* 生成中仅作状态指示：取消入口唯一收敛在进度卡内，避免同屏两个同名动作 */
              <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8" disabled>
                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                生成中…
              </Button>
            ) : (
              <Button size="sm" className="rounded-xl gap-1.5 h-8" onClick={handleGenerate} disabled={!sessionId && !subjectId}>
                <Sparkles className="h-3.5 w-3.5" />
                一键生成
              </Button>
            )}
          </div>
        </div>

        {/* C2: 生成完成 — 结果摘要卡 */}
        {showResultCard && resultStats && (
          <div className="px-6 pt-3">
            <GenerationResultCard
              title="卡片已生成"
              stats={[
                { label: "卡片数", value: String(resultStats.cardCount) },
                { label: "卡片组", value: String(resultStats.deckCount) },
              ]}
              ctaLabel="开始复习"
              onCta={() => {
                setShowResultCard(false);
                if (currentDeck) setView("cards");
              }}
              onRegenerate={handleGenerate}
              onEdit={() => {
                setShowResultCard(false);
                if (currentDeck) setView("preview");
              }}
            />
          </div>
        )}
        {/* 内容: 空状态 或 卡片组网格 */}
        <div className="flex-1 overflow-y-auto p-6">
          {decks.length === 0 ? (
            decksError ? (
              <StateBlock
                variant="error"
                title="卡片组加载失败"
                description="网络或服务暂时不可用，已有数据不会丢失。"
                onRetry={reloadDecks}
              />
            ) : loading || decksLoading || isGenerating || generating ? (
              /* 生成中只呈现进度卡：不再与空状态说明文案同时出现（同一件事说两遍） */
              <div className="flex flex-col items-center justify-center h-full gap-6 text-muted-foreground">
                <GenerationProgress
                  phases={FLASHCARD_PHASES}
                  title="正在生成学习卡片"
                  status="running"
                  onCancel={isGenerating ? cancelGeneration : undefined}
                />
              </div>
            ) : (
              <div className="flex flex-col items-center justify-center h-full gap-6 text-muted-foreground">
                <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
                  <Layers className="h-7 w-7 text-muted-foreground/40" />
                </div>
                <div className="text-center space-y-1.5">
                  <p className="text-sm font-medium">尚无学习卡片组</p>
                  <p className="text-xs text-muted-foreground/50 max-w-xs">
                    AI 将从文档中提取核心知识点生成卡片组，帮助你高效记忆
                  </p>
                </div>
                <Button onClick={handleGenerate} disabled={!sessionId && !subjectId} className="rounded-xl gap-2 h-10">
                  <Sparkles className="h-4 w-4" />一键生成学习任务
                </Button>
                {subjectId && (
                  <p className="text-xs text-muted-foreground/60 max-w-xs text-center">
                    将创建「学科综合闪卡」：从本学科全部文档中跨文档提取知识点
                  </p>
                )}
              </div>
            )
          ) : isGenerating ? (
            <GenerationProgress
              phases={FLASHCARD_PHASES}
              title="正在生成学习卡片"
              status="running"
              onCancel={cancelGeneration}
            />
          ) : (
            <div className="space-y-6 max-w-5xl mx-auto">
              {(() => {
                const subjectDecks = subjectId ? decks.filter((d) => d.subjectId) : decks;
                const docDecks = subjectId ? decks.filter((d) => !d.subjectId) : [];
                const docDecksByDoc = new Map<number, DeckRecord[]>();
                for (const d of docDecks) {
                  if (d.docId == null) continue;
                  const list = docDecksByDoc.get(d.docId) ?? [];
                  list.push(d);
                  docDecksByDoc.set(d.docId, list);
                }

                const renderDeckCard = (deck: DeckRecord) => (
                  <Card
                    key={deck.id}
                    className="group relative cursor-pointer rounded-2xl border-border/60 shadow-sm hover:shadow-md hover:border-primary/30 transition-all"
                    onClick={() => enterDeck(deck)}
                  >
                    {/* 删除按钮 — 悬停显示 */}
                    <button
                      onClick={(e) => handleDeleteDeck(e, deck.id)}
                      className="absolute top-3 right-3 opacity-0 max-md:opacity-100 group-hover:opacity-60 hover:!opacity-100 hover:text-destructive rounded-md min-w-[44px] min-h-[44px] p-2 transition-opacity z-10"
                      title="删除此卡片组"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>

                    <CardContent className="p-5 space-y-2">
                      <div className="flex items-center gap-2">
                        <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-primary/10">
                          <Layers className="h-4 w-4 text-primary" />
                        </div>
                        <span className="text-[11px] font-medium text-muted-foreground uppercase tracking-wider">FLASHCARD</span>
                      </div>
                      <p className="text-sm font-medium text-foreground/85 leading-snug pr-6">{deck.title}</p>
                      <div className="flex items-center gap-2">
                        <p className="text-[11px] text-muted-foreground/50">{new Date(deck.createdAt).toLocaleString("zh-CN")}</p>
                        {/* 24h 内新建标签 */}
                        {isNewDeck(deck.createdAt) && (
                          <span className="inline-flex items-center gap-0.5 text-[11px] font-medium text-amber-600 dark:text-amber-400 bg-amber-100 dark:bg-amber-900/30 px-1.5 py-0.5 rounded-md">
                            <Sparkle className="h-2.5 w-2.5" />
                            New
                          </span>
                        )}
                      </div>
                    </CardContent>
                  </Card>
                );

                const gridCls = "grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-3";

                return (
                  <>
                    {subjectId && subjectDecks.length > 0 && (
                      <div>
                        <p className="text-xs font-semibold text-foreground/70 mb-2 flex items-center gap-1.5 uppercase tracking-wider">
                          <Sparkles className="h-3 w-3 text-primary" /> 学科综合（跨文档）
                        </p>
                        <div className={gridCls}>{subjectDecks.map(renderDeckCard)}</div>
                      </div>
                    )}
                    {subjectId && Array.from(docDecksByDoc.entries()).map(([docIdKey, list]) => (
                      <div key={docIdKey}>
                        <p className="text-xs font-semibold text-foreground/70 mb-2 uppercase tracking-wider">
                          {docNameMap?.[docIdKey] ?? `文档 #${docIdKey}`}
                        </p>
                        <div className={gridCls}>{list.map(renderDeckCard)}</div>
                      </div>
                    ))}
                    {!subjectId && <div className={gridCls}>{decks.map(renderDeckCard)}</div>}
                  </>
                );
              })()}
            </div>
          )}
        </div>

        <ExportBottomSheet
          open={showExportSheet}
          onClose={() => setShowExportSheet(false)}
          options={[
            { icon: Download, title: "导出 CSV", description: "表格格式，可导入 Anki 等工具", onClick: handleExportCSV },
            { icon: Download, iconColor: "text-primary", title: "PDF — 左右对照", description: "每张卡片左侧问题、右侧答案", onClick: () => handleExportPDF("side-by-side") },
            { icon: Download, iconColor: "text-teal-500", title: "PDF — Anki 风格", description: "所有问题在前，答案在后（分页打印）", onClick: () => handleExportPDF("anki") },
          ]}
        />
      </div>
    );
  }

  // ═══════════════ 预览视图 (生成后检视) ═══════════════
  if (view === "preview") {
    return (
      <div className="flex flex-col h-full">
        <div className="flex items-center justify-between px-3 sm:px-6 py-2 sm:py-3 border-b bg-muted/20 shrink-0">
          <div>
            <h2 className="text-xs sm:text-sm font-medium text-foreground/80 flex items-center gap-1.5 sm:gap-2">
              <Sparkles className="h-3.5 w-3.5 sm:h-4 sm:w-4 text-primary" />
              生成预览
            </h2>
            <p className="text-[11px] text-muted-foreground/60">{currentDeck?.title} · {cards.length} 张卡片</p>
          </div>
          <div className="flex items-center gap-2">
            <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8 text-xs border-destructive/20 text-destructive hover:bg-destructive/10" onClick={async () => {
              if (currentDeck && await confirm({ title: "放弃卡片", description: "确定放弃这组卡片？已生成的内容将被删除。", confirmLabel: "放弃", destructive: true })) {
                try {
                  await deleteDeck(currentDeck.id);
                  queryClient.setQueryData<DeckRecord[]>(decksKey, (prev) => prev?.filter((d) => d.id !== currentDeck.id));
                  toast.success("已放弃该组卡片");
                  setView("decks");
                } catch { toast.error("删除失败"); }
              }
            }}>
              <Trash2 className="h-3.5 w-3.5" />
              放弃重来
            </Button>
            <Button size="sm" className="rounded-xl gap-1.5 h-8 text-xs" onClick={() => {
              setCurrentIdx(0);
              setFlipped(false);
              setView("cards");
            }}>
              <Sparkle className="h-3.5 w-3.5" />
              开始学习
            </Button>
          </div>
        </div>
        <div className="flex-1 overflow-y-auto p-4">
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 max-w-4xl mx-auto">
            {cards.map((card, i) => (
              <Card key={card.id ?? i} className="relative group rounded-xl border-border/50 bg-card/80 shadow-sm">
                {/* Hover actions */}
                <div className="absolute top-2 right-2 flex items-center gap-1 opacity-0 max-md:opacity-100 group-hover:opacity-100 transition-opacity z-10">
                  <button type="button" onClick={(e) => { e.stopPropagation(); handleToggleImportant(card.id); }}
                    className={`min-w-[44px] min-h-[44px] flex items-center justify-center rounded active:bg-muted transition-colors ${card.isImportant ? "text-amber-400 hover:text-amber-500" : "text-muted-foreground/50 hover:text-amber-400"}`} title={card.isImportant ? "取消重要标记" : "标记为重要"}>
                    <Star className={`h-3 w-3 ${card.isImportant ? "fill-amber-400" : ""}`} />
                  </button>
                  <button type="button" onClick={() => { setEditingCardId(card.id); setEditForm({ question: card.question, answer: card.answer, explanation: card.explanation ?? "" }); }}
                    className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded active:bg-muted hover:bg-muted text-muted-foreground/50 hover:text-foreground" title="编辑">
                    <Pencil className="h-3 w-3" />
                  </button>
                  <button type="button" onClick={async () => { if (await confirm({ title: "删除卡片", description: "确定删除这张卡片？", confirmLabel: "删除", destructive: true })) { deleteFlashcard(card.id).then(() => { setCards(prev => prev.filter(c => c.id !== card.id)); toast.success("已删除"); }).catch(() => toast.error("删除失败")); } }}
                    className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded active:bg-destructive/10 hover:bg-destructive/10 text-muted-foreground/50 hover:text-destructive" title="删除">
                    <X className="h-3 w-3" />
                  </button>
                </div>

                {editingCardId === card.id ? (
                  <CardContent className="p-4 space-y-2">
                    <textarea value={editForm.question} onChange={e => setEditForm(f => ({...f, question: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="问题" rows={2} />
                    <textarea value={editForm.answer} onChange={e => setEditForm(f => ({...f, answer: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="答案" rows={2} />
                    <textarea value={editForm.explanation} onChange={e => setEditForm(f => ({...f, explanation: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="解析（可选）" rows={2} />
                    <div className="flex justify-end gap-1">
                      <Button variant="ghost" size="sm" className="h-6 text-xs" onClick={() => setEditingCardId(null)} disabled={saving}>取消</Button>
                      <Button size="sm" className="h-6 text-xs" disabled={saving} onClick={async () => {
                        setSaving(true);
                        try {
                          await updateFlashcard(card.id, { question: editForm.question, answer: editForm.answer, explanation: editForm.explanation });
                          setCards(prev => prev.map(c => c.id === card.id ? { ...c, question: editForm.question, answer: editForm.answer, explanation: editForm.explanation } : c));
                          setEditingCardId(null);
                          toast.success("已保存");
                        } catch { toast.error("保存失败"); }
                        setSaving(false);
                      }}>{saving ? "保存中..." : "保存"}</Button>
                    </div>
                  </CardContent>
                ) : (
                  <CardContent className="p-0">
                    {/* 问题区 */}
                    <div className="px-4 pt-4 pb-3">
                      <div className="flex items-center gap-1.5 mb-1.5">
                        <span className="flex h-5 w-5 items-center justify-center rounded bg-primary/10 text-[11px] font-bold text-primary">{i + 1}</span>
                        <span className="text-[11px] font-semibold text-primary/50 uppercase tracking-wider">问题</span>
                        {card.isImportant && (
                          <Star className="h-3 w-3 fill-amber-400 text-amber-400" />
                        )}
                      </div>
                      <p className="text-[13px] text-foreground/85 leading-relaxed font-medium">{card.question}</p>
                    </div>

                    {/* 分割线 */}
                    <div className="mx-4 h-px bg-gradient-to-r from-transparent via-border/50 to-transparent" />

                    {/* 答案区 — 带微妙背景 */}
                    <div className="px-4 pt-3 pb-4 bg-teal-50/30 dark:bg-teal-950/5 rounded-b-xl">
                      <div className="flex items-center gap-1.5 mb-1.5">
                        <span className="w-1.5 h-1.5 rounded-full bg-teal-500" />
                        <span className="text-[11px] font-semibold text-teal-600/60 dark:text-teal-400/60 uppercase tracking-wider">答案</span>
                      </div>
                      <p className="text-[13px] text-foreground/70 leading-relaxed">{card.answer}</p>
                      {card.explanation && (
                        <p className="mt-2 text-[11px] text-muted-foreground/50 leading-relaxed italic">
                          💡 {card.explanation}
                        </p>
                      )}
                    </div>
                  </CardContent>
                )}
              </Card>
            ))}
          </div>
        </div>
      </div>
    );
  }

  // ═══════════════ 卡片详情视图 (翻转学习) ═══════════════
  const card = displayCards[currentIdx];
  const answerSplit = card ? splitAnswer(card.answer) : null;
  return (
    <div className="flex flex-col h-full">
      {/* 面包屑导航 — 可折叠 */}
      <div className="shrink-0 overflow-hidden transition-all duration-300 ease-in-out" style={{ height: navCollapsed ? 0 : "auto" }}>
        <div className="flex items-center gap-2 px-4 py-2 border-b bg-muted/20">
          <Button variant="ghost" size="sm" className="h-7 rounded-lg text-xs gap-1.5" onClick={() => { setView("decks"); reloadDecks(); }}>
            <ArrowLeft className="h-3 w-3" />
            返回卡片组
          </Button>
          <span className="text-[11px] text-muted-foreground/40">/</span>
          <span className="text-[11px] text-muted-foreground truncate max-w-[200px]">{currentDeck?.title ?? ""}</span>
          <button
            type="button"
            onClick={toggleShuffle}
            className={`flex h-6 w-6 items-center justify-center rounded-md transition-all ${shuffled ? "text-primary bg-primary/10" : "text-muted-foreground/40 hover:text-foreground hover:bg-muted"}`}
            title={shuffled ? "关闭随机顺序" : "随机顺序"}
          >
            <Shuffle className="h-3.5 w-3.5" />
          </button>
          <div className="flex-1" />
          <button
            type="button"
            onClick={() => setNavCollapsed(true)}
            className="flex h-6 w-6 items-center justify-center rounded-md text-muted-foreground/40 hover:text-foreground hover:bg-muted transition-all"
            title="收起导航栏"
          >
            <ChevronRight className="h-3.5 w-3.5 rotate-90" />
          </button>
        </div>
      </div>

      {/* 折叠态 — 悬浮小药丸 */}
      {navCollapsed && (
        <div className="shrink-0 px-3 py-1.5">
          <button
            type="button"
            onClick={() => setNavCollapsed(false)}
            className="group inline-flex items-center gap-1.5 rounded-full bg-muted/40 hover:bg-muted/70 backdrop-blur-sm border border-border/30 px-3 py-1 transition-all duration-200"
            title="展开导航栏"
          >
            <ArrowLeft
              className="h-3 w-3 text-muted-foreground/50 group-hover:text-foreground transition-colors cursor-pointer"
              onClick={(e) => { e.stopPropagation(); setView("decks"); reloadDecks(); }}
            />
            <span className="text-[11px] text-muted-foreground/60 group-hover:text-foreground/80 truncate max-w-[180px] transition-colors">
              {currentDeck?.title ?? ""}
            </span>
            <Shuffle
              className={`h-3 w-3 cursor-pointer transition-colors ${shuffled ? "text-primary" : "text-muted-foreground/30 group-hover:text-muted-foreground/60"}`}
              onClick={(e) => { e.stopPropagation(); toggleShuffle(); }}
            />
            <ChevronRight className="h-3 w-3 -rotate-90 text-muted-foreground/30 group-hover:text-muted-foreground/60 transition-colors" />
          </button>
        </div>
      )}

      {/* 翻转卡片 — 大尺寸展示 */}
      <div className="flex-1 flex flex-col items-center justify-center gap-3 sm:gap-6 px-3 sm:px-8 overflow-y-auto py-3 sm:py-4">
        <div className="flex items-center gap-2">
          <p className="text-[11px] sm:text-xs text-muted-foreground/40 tracking-wider">{currentIdx + 1} / {displayCards.length}</p>
          {card && (
            <button
              type="button"
              onClick={(e) => { e.stopPropagation(); handleToggleImportant(card.id); }}
              className="flex h-7 w-7 sm:h-8 sm:w-8 items-center justify-center rounded-full transition-all hover:bg-amber-100 dark:hover:bg-amber-900/30"
              title={card.isImportant ? "取消重要标记" : "标记为重要"}
            >
              <Star className={`h-4 w-4 sm:h-5 sm:w-5 transition-colors ${card.isImportant ? "fill-amber-400 text-amber-400" : "text-muted-foreground/30 hover:text-amber-400"}`} />
            </button>
          )}
        </div>

        {/* 容器: 宽大 + 渐变边框光晕 + 动画 */}
        <div
          className="w-full max-w-[800px] cursor-pointer [perspective:1200px] animate-card-enter [touch-action:pan-y]"
          key={currentIdx}
          tabIndex={0}
          role="button"
          aria-label={flipped ? "翻回问题面" : "翻转查看答案"}
          onClick={() => {
            if (swipedRef.current) { swipedRef.current = false; return; }
            setFlipped((v) => !v);
          }}
          onPointerDown={handleCardPointerDown}
          onPointerUp={handleCardPointerUp}
          // 键盘翻转统一由 window 层 handleCardKeyboard 处理，避免与 onKeyDown 双触发
        >
          <div
            className="relative w-full min-h-[260px] sm:min-h-[450px] transition-transform duration-300 [transform-style:preserve-3d]"
            style={{ transform: flipped ? "rotateY(180deg)" : "rotateY(0deg)" }}
          >
            {/* Front — 问题 */}
            <Card className="absolute inset-0 rounded-3xl shadow-2xl [backface-visibility:hidden]
              border border-transparent bg-clip-padding
              before:absolute before:inset-0 before:rounded-3xl before:p-[1px] before:bg-gradient-to-br before:from-primary/40 before:via-primary/10 before:to-transparent before:-z-10 before:[mask:linear-gradient(#fff_0_0)_content-box,linear-gradient(#fff_0_0)] before:[mask-composite:exclude]
              bg-card">
              <CardContent className="flex flex-col items-center justify-center p-4 sm:p-8 h-full min-h-[260px] sm:min-h-[450px]">
                <span className="text-[11px] font-medium text-muted-foreground/40 uppercase tracking-[0.2em] mb-3 sm:mb-6">问题</span>
                <p className="text-base sm:text-3xl text-center leading-relaxed text-foreground/90 font-medium max-w-2xl">
                  {card?.question}
                </p>
                <p className="mt-4 sm:mt-8 text-[11px] sm:text-xs text-muted-foreground/30">
                  点击翻转查看答案
                  <span className="md:hidden"> · 左右滑动切卡</span>
                </p>
              </CardContent>
            </Card>

            {/* Back — 答案 */}
            <Card className="absolute inset-0 rounded-3xl shadow-2xl [backface-visibility:hidden] [transform:rotateY(180deg)]
              border border-transparent bg-clip-padding
              before:absolute before:inset-0 before:rounded-3xl before:p-[1px] before:bg-gradient-to-br before:from-teal-400/40 before:via-teal-400/10 before:to-transparent before:-z-10 before:[mask:linear-gradient(#fff_0_0)_content-box,linear-gradient(#fff_0_0)] before:[mask-composite:exclude]
              bg-card overflow-hidden">
              {/* 顶部装饰区 — 渐变背景 */}
              <div className="absolute inset-x-0 top-0 h-28 bg-gradient-to-b from-teal-50/60 to-transparent dark:from-teal-950/20 dark:to-transparent pointer-events-none" />

              <CardContent className="relative flex flex-col h-full min-h-[260px] sm:min-h-[450px] overflow-y-auto overscroll-contain">
                {/* 答案区域 — 分层显示: 核心答案 + 可展开详情 */}
                <div className="flex-1 flex flex-col justify-center px-4 sm:px-14 py-4 sm:py-14">
                  {/* 标签 */}
                  <div className="flex items-center gap-2 mb-2 sm:mb-5">
                    <span className="inline-flex items-center gap-1.5 text-[11px] sm:text-[11px] font-bold text-teal-600 dark:text-teal-400 uppercase tracking-[0.2em] bg-teal-100/60 dark:bg-teal-900/20 rounded-md px-2 py-0.5">
                      <span className="w-1.5 h-1.5 rounded-full bg-teal-500" />
                      答案
                    </span>
                  </div>

                  {/* Layer 1: 核心答案 — 大字醒目, 始终可见 */}
                  <p className="text-base sm:text-2xl leading-relaxed text-foreground/90 font-semibold tracking-tight max-w-xl">
                    {answerSplit?.isShort ? card?.answer : answerSplit?.core}
                  </p>

                  {/* Layer 2: 可展开详情 — 仅长答案显示 */}
                  {answerSplit && !answerSplit.isShort && answerSplit.detail && (
                    <>
                      <button
                        type="button"
                        onClick={(e) => { e.stopPropagation(); setExpanded((v) => !v); }}
                        className="flex items-center gap-2 mt-4 sm:mt-5 w-full max-w-xl rounded-xl border border-teal-200/60 dark:border-teal-800/40 bg-teal-50/50 dark:bg-teal-950/20 px-4 h-11 text-sm font-medium text-teal-700 dark:text-teal-300 hover:bg-teal-100/80 dark:hover:bg-teal-900/30 active:scale-[0.98] transition-all"
                      >
                        <ChevronDown className={`h-4 w-4 shrink-0 transition-transform duration-300 ${expanded ? "rotate-180" : ""}`} />
                        {expanded ? "收起详细解释" : "查看详细解释"}
                      </button>

                      <div
                        className="overflow-hidden transition-all duration-300 ease-in-out max-w-xl"
                        style={{ maxHeight: expanded ? "1200px" : "0px", opacity: expanded ? 1 : 0 }}
                      >
                        <p className="mt-3 text-sm sm:text-base font-normal text-foreground/70 leading-relaxed whitespace-pre-wrap">
                          {answerSplit.detail}
                        </p>

                        {/* 解析区 — 独立卡片式设计 */}
                        {card?.explanation && (
                          <div className="mt-3 sm:mt-4 rounded-xl bg-muted/30 dark:bg-muted/10 border border-border/20 p-3 sm:p-5">
                            <div className="flex items-center gap-2 mb-2.5">
                              <div className="flex h-5 w-5 items-center justify-center rounded bg-amber-100 dark:bg-amber-900/30">
                                <Lightbulb className="h-3 w-3 text-amber-600 dark:text-amber-400" />
                              </div>
                              <span className="text-[11px] font-semibold text-amber-700 dark:text-amber-400 uppercase tracking-wider">解析</span>
                            </div>
                            <p className="text-xs sm:text-sm leading-relaxed text-foreground/65">{card.explanation}</p>
                          </div>
                        )}
                      </div>
                    </>
                  )}

                  {/* 短答案: 直接显示解析（如有） */}
                  {answerSplit?.isShort && card?.explanation && (
                    <div className="mt-3 sm:mt-5 rounded-xl bg-muted/30 dark:bg-muted/10 border border-border/20 p-3 sm:p-5 max-w-xl">
                      <div className="flex items-center gap-2 mb-2.5">
                        <div className="flex h-5 w-5 items-center justify-center rounded bg-amber-100 dark:bg-amber-900/30">
                          <span className="text-[11px]">💡</span>
                        </div>
                        <span className="text-[11px] font-semibold text-amber-700 dark:text-amber-400 uppercase tracking-wider">解析</span>
                      </div>
                      <p className="text-xs sm:text-sm leading-relaxed text-foreground/65">{card.explanation}</p>
                    </div>
                  )}
                </div>
              </CardContent>
            </Card>
          </div>
        </div>

        {/* 导航 */}
        <div className="flex items-center gap-3">
          <Button variant="outline" size="icon" className="max-md:h-10 max-md:w-10 h-8 w-8 rounded-lg" disabled={currentIdx === 0} onClick={() => goTo(currentIdx - 1)}>
            <ChevronLeft className="h-4 w-4" />
          </Button>
          <Button variant="outline" size="icon" className="max-md:h-10 max-md:w-10 h-8 w-8 rounded-lg" disabled={currentIdx >= displayCards.length - 1} onClick={() => goTo(currentIdx + 1)}>
            <ChevronRight className="h-4 w-4" />
          </Button>
          <Button
            variant={shuffled ? "default" : "outline"}
            size="icon"
            className={`h-8 w-8 rounded-lg ${shuffled ? "bg-primary/90 hover:bg-primary" : ""}`}
            onClick={toggleShuffle}
            title={shuffled ? "关闭随机顺序" : "随机顺序（洗牌）"}
          >
            <Shuffle className="h-4 w-4" />
          </Button>
          <Button variant="ghost" size="sm" className="ml-auto rounded-lg text-xs gap-1.5 h-8" onClick={async () => { if (await confirm({ title: "重新生成", description: "重新生成将覆盖当前卡片，确定继续？", confirmLabel: "继续" })) handleGenerate(); }} disabled={isGenerating}>
            {isGenerating ? <RotateCw className="h-3.5 w-3.5 animate-spin" /> : <Sparkles className="h-3.5 w-3.5" />}
            开启新任务
          </Button>
          <Button variant="outline" size="icon" className="h-8 w-8 rounded-lg" onClick={() => setShowExportSheet(true)} title="导出">
            <Download className="h-4 w-4" />
          </Button>
        </div>

        {/* SM-2 自评按钮 — 翻转后显示 */}
        {flipped && (
          <div className="flex items-center gap-1.5 sm:gap-2 pb-2 flex-wrap justify-center">
            {selfAssessed ? (
              <Button
                size="sm"
                variant="default"
                className="max-md:h-11 rounded-lg h-8 text-xs gap-1"
                onClick={() => {
                  if (currentIdx < displayCards.length - 1) {
                    goTo(currentIdx + 1);
                  } else {
                    setView("decks");
                    toast.success("本轮复习完成！");
                  }
                }}
              >
                {currentIdx < displayCards.length - 1 ? "下一张" : "完成复习"}
                <ChevronRight className="h-3 w-3" />
              </Button>
            ) : (
              <>
                <span className="text-[11px] text-muted-foreground/40 mr-1">自评:</span>
                <Button size="sm" variant="outline" className="max-md:flex-1 max-md:min-w-[64px] max-md:h-11 rounded-lg h-7 sm:h-8 text-[11px] sm:text-xs gap-1 border-red-200 dark:border-red-800 text-red-600 dark:text-red-400 hover:bg-red-50 dark:hover:bg-red-950/30" onClick={() => handleSelfAssess(1)}>
                  <kbd className="text-[11px] font-mono bg-red-100 dark:bg-red-900/40 px-1 rounded">1</kbd> 忘了
                </Button>
                <Button size="sm" variant="outline" className="max-md:flex-1 max-md:min-w-[64px] max-md:h-11 rounded-lg h-7 sm:h-8 text-[11px] sm:text-xs gap-1 border-orange-200 dark:border-orange-800 text-orange-600 dark:text-orange-400 hover:bg-orange-50 dark:hover:bg-orange-950/30" onClick={() => handleSelfAssess(2)}>
                  <kbd className="text-[11px] font-mono bg-orange-100 dark:bg-orange-900/40 px-1 rounded">2</kbd> 模糊
                </Button>
                <Button size="sm" variant="outline" className="max-md:flex-1 max-md:min-w-[64px] max-md:h-11 rounded-lg h-7 sm:h-8 text-[11px] sm:text-xs gap-1 border-green-200 dark:border-green-800 text-green-600 dark:text-green-400 hover:bg-green-50 dark:hover:bg-green-950/30" onClick={() => handleSelfAssess(3)}>
                  <kbd className="text-[11px] font-mono bg-green-100 dark:bg-green-900/40 px-1 rounded">3</kbd> 记住
                </Button>
                <Button size="sm" variant="outline" className="max-md:flex-1 max-md:min-w-[64px] max-md:h-11 rounded-lg h-7 sm:h-8 text-[11px] sm:text-xs gap-1 border-teal-200 dark:border-teal-800 text-teal-600 dark:text-teal-400 hover:bg-teal-50 dark:hover:bg-teal-950/30" onClick={() => handleSelfAssess(4)}>
                  <kbd className="text-[11px] font-mono bg-teal-100 dark:bg-teal-900/40 px-1 rounded">4</kbd> 秒答
                </Button>
                <span className="hidden sm:inline text-[11px] text-muted-foreground/30 ml-1">快捷键 1-4</span>
              </>
            )}
          </div>
        )}
      </div>

      <ExportBottomSheet
        open={showExportSheet}
        onClose={() => setShowExportSheet(false)}
        options={[
          { icon: Download, title: "导出 CSV", description: "表格格式，可导入 Anki 等工具", onClick: handleExportCSV },
          { icon: Download, iconColor: "text-primary", title: "PDF — 左右对照", description: "每张卡片左侧问题、右侧答案", onClick: () => handleExportPDF("side-by-side") },
          { icon: Download, iconColor: "text-teal-500", title: "PDF — Anki 风格", description: "所有问题在前，答案在后（分页打印）", onClick: () => handleExportPDF("anki") },
        ]}
      />
      {confirmDialog}
    </div>
  );
}
