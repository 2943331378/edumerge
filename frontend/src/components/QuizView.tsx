"use client";

/**
 * 测试题组件 — 分层治理与生命周期管理
 *
 * 架构设计遵循数据素质要求:
 * - 分层组织: Deck(组) → Quiz(题目), 实现评测资源的层级化管理
 * - 生命周期: 创建(一键生成) → 使用(答题评分) → 归档/删除
 * - 可追溯性: 每题记录 sourceSegment, 可溯源至原始文档片段
 * - 数据治理: 通过 deck_id 外键实现题目与组的关联, 支持分组查询与清理
 */

import { useState, useEffect, useRef, useCallback, memo } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Sparkles, HelpCircle, RotateCw, ArrowLeft, ChevronRight, Check, X, Trash2, Sparkle, Target, Pencil, Download, Clock, PenLine, Timer, Activity, Loader2 } from "lucide-react";
import { GenerationProgress, QUIZ_PHASES } from "@/components/GenerationProgress";
import { GenerationResultCard } from "@/components/GenerationResultCard";
import { StateBlock } from "@/components/ui/state-block";
import { cn } from "@/lib/utils";
import { toast } from "sonner";
import type { DeckRecord, QuizItem, QuizAttemptRecord, WeaknessItem } from "@/lib/api";
import { listDecks, listQuizzesByDeck, generateQuizzes as generateApi, deleteDeck, saveQuizAttempt, listQuizAttempts, updateQuiz, deleteQuiz, listWeakness, listWeaknessBySubject } from "@/lib/api";
import { ErrorBookView } from "@/components/ErrorBookView";
import { generateQuizVariations, variationDeckId } from "@/lib/quizVariation";
import { EssayView } from "@/components/EssayView";
import { ExamSimulatorView } from "@/components/ExamSimulatorView";
import { QuizVerifyBadge } from "@/components/QuizVerifyBadge";
import { saveProgress, loadProgress, clearProgress, quizProgressKey } from "@/lib/progressStorage";
import { MathText } from "@/components/MathText";
import { isAnswerMatch, isMultiCorrect, isAnsweredCorrect, isBlankAnswer } from "@/lib/answerJudge";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { track } from "@/lib/analytics";
import { queryKeys } from "@/lib/queryKeys";
import { useGenerationJob } from "@/hooks/useGenerationJob";

/**
 * 跨挂载共享进行中的生成 AbortController — 切换步骤不中断生成，
 * 重新进入视图后仍可取消。key = quiz:{docId | s{subjectId}}。
 */
const ACTIVE_QUIZ_ABORTS = new Map<string, AbortController>();
const quizAbortKey = (docId: number | null, subjectId: number | null) =>
  `quiz:${docId ?? `s${subjectId}`}`;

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

function isNewDeck(createdAt: string): boolean {
  return Date.now() - new Date(createdAt).getTime() < 24 * 60 * 60 * 1000;
}

/** 难度归一: 缺失/非法难度按中等(3)处理 */
function difficultyOf(q: QuizItem): number {
  return q.difficulty && q.difficulty >= 1 && q.difficulty <= 5 ? q.difficulty : 3;
}

/** 当前 θ 对应的目标难度 (clamp 1-5): 3 为起点, 答对升、答错降 */
function targetDifficulty(theta: number): number {
  return Math.max(1, Math.min(5, Math.round(3 + theta)));
}

/** 自适应选题: 从剩余池中选择难度最接近目标难度的题 (IRT 简化的贪心近似) */
function pickNextAdaptive(remaining: QuizItem[], theta: number): QuizItem | null {
  const target = targetDifficulty(theta);
  let best: QuizItem | null = null;
  let bestDist = Infinity;
  for (const q of remaining) {
    const dist = Math.abs(difficultyOf(q) - target);
    if (dist < bestDist) { bestDist = dist; best = q; }
  }
  return best;
}

/** 格式化秒数为 MM:SS */
function formatElapsed(seconds: number): string {
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return `${m}:${s.toString().padStart(2, "0")}`;
}

/**
 * #30 修复: 独立计时显示组件 — 每秒自刷但只重渲染自身，
 * 避免父组件（题目卡/选项/导航）被计时器每秒带动重渲染
 */
const TimerText = memo(function TimerText({ startTime }: { startTime: Date | null }) {
  const [sec, setSec] = useState(0);
  useEffect(() => {
    if (!startTime) return;
    setSec(0);
    const id = setInterval(() => {
      setSec(Math.floor((Date.now() - startTime.getTime()) / 1000));
    }, 1000);
    return () => clearInterval(id);
  }, [startTime]);
  return <>{formatElapsed(startTime ? sec : 0)}</>;
});

type QuizOverview = {
  decks: DeckRecord[];
  attempts: QuizAttemptRecord[];
  weakness: WeaknessItem[];
};

const EMPTY_DECKS: DeckRecord[] = [];
const EMPTY_ATTEMPTS: QuizAttemptRecord[] = [];
const EMPTY_WEAKNESS: WeaknessItem[] = [];

export function QuizView({ docId, docUuid, sessionId, subjectId = null, docNameMap, onGenerated, onContextChange, embedded, sectionContext, startChunk, endChunk, generateTrigger, onTriggerConsumed, generating = false, onGeneratingChange }: Props) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const queryClient = useQueryClient();
  const [view, setView] = useState<"decks" | "quiz">("decks");
  const quizKey = queryKeys.quizOverview(docId, subjectId);
  const {
    data: overview,
    isLoading: decksLoading,
    isError: decksError,
    refetch,
  } = useQuery<QuizOverview>({
    queryKey: quizKey,
    queryFn: async () => {
      const [deckList, attemptList, weaknessData] = await Promise.all([
        listDecks(docId ?? undefined, "QUIZ", subjectId ?? undefined, !!subjectId),
        listQuizAttempts(docId ?? 0, 50, subjectId ?? undefined),
        subjectId
          ? listWeaknessBySubject(subjectId).catch(() => [])
          : listWeakness(docId!).catch(() => []),
      ]);
      return { decks: deckList, attempts: attemptList, weakness: weaknessData };
    },
    enabled: !!(docId || subjectId),
  });
  const decks = overview?.decks ?? EMPTY_DECKS;
  const attempts = overview?.attempts ?? EMPTY_ATTEMPTS;
  const weakness = overview?.weakness ?? EMPTY_WEAKNESS;
  const reloadDecks = useCallback(() => {
    void refetch();
  }, [refetch]);
  const [quizzes, setQuizzes] = useState<QuizItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [isGenerating, setIsGenerating] = useState(false);
  const [showResultCard, setShowResultCard] = useState(false);
  const [resultStats, setResultStats] = useState<{ questionCount: number; deckCount: number } | null>(null);
  const [currentDeck, setCurrentDeck] = useState<DeckRecord | null>(null);
  const [currentIdx, setCurrentIdx] = useState(0);
  const [selected, setSelected] = useState<string | null>(null);
  const [submitted, setSubmitted] = useState(false);
  const [navCollapsed, setNavCollapsed] = useState(true);
  const [score, setScore] = useState(0);
  const [answers, setAnswers] = useState<{ quizId: number; selectedAnswer: string; correct: boolean }[]>([]);

  // Wrong-answer review mode
  const [reviewMode, setReviewMode] = useState(false);
  const [reviewIdx, setReviewIdx] = useState(0);
  const [reviewScore, setReviewScore] = useState(0);
  const [reviewAnswers, setReviewAnswers] = useState<{ quizId: number; selectedAnswer: string; correct: boolean }[]>([]);
  const [reviewSubmitted, setReviewSubmitted] = useState(false);
  const [reviewSelected, setReviewSelected] = useState<string | null>(null);

  const [manageMode, setManageMode] = useState(false);
  const [editingQuizId, setEditingQuizId] = useState<number | null>(null);
  const [editQuizForm, setEditQuizForm] = useState({ question: "", options: "", answer: "", explanation: "" });
  const [saving, setSaving] = useState(false);
  const [showErrorBook, setShowErrorBook] = useState(false);
  useEffect(() => {
    if (docId == null || subjectId != null) return;
    try {
      if (sessionStorage.getItem("edumerge_open_error_book") === String(docId)) {
        sessionStorage.removeItem("edumerge_open_error_book");
        setShowErrorBook(true);
      }
    } catch { /* storage 不可用时仍可从工具栏进入 */ }
  }, [docId, subjectId]);
  const [showEssay, setShowEssay] = useState(false);
  const [showExam, setShowExam] = useState(false);

  // 自适应难度 (IRT 简化版): θ 估计 + 难度就近选题, 答对升难度/答错降难度
  const [adaptive, setAdaptive] = useState(false);
  const [theta, setTheta] = useState(0);
  const [adaptiveOrder, setAdaptiveOrder] = useState<QuizItem[]>([]);

  // Timer state — elapsed quiz time
  const [startTime, setStartTime] = useState<Date | null>(null);
  const [elapsedSeconds, setElapsedSeconds] = useState(0);
  const timerRef = useRef<ReturnType<typeof setInterval> | null>(null);

  const wrongQuizzes = quizzes.filter((q) => answers.some((a) => a.quizId === q.id && !a.correct));

  const handleExportCSV = () => {
    if (quizzes.length === 0) { toast.info("暂无题目可导出"); return; }
    const escapeCSV = (s: string) => `"${s.replace(/"/g, '""')}"`;
    const header = "题目,选项,正确答案,解析";
    const rows = quizzes.map((q) => [
      escapeCSV(q.question),
      escapeCSV(q.options.join(" | ")),
      escapeCSV(q.answer),
      escapeCSV(q.explanation ?? ""),
    ].join(","));
    const csv = "﻿" + [header, ...rows].join("\n");
    const blob = new Blob([csv], { type: "text/csv;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `测验_${currentDeck?.title ?? "导出"}_${new Date().toISOString().slice(0, 10)}.csv`;
    a.click();
    // 延迟 revoke，避免部分浏览器（Safari/旧 Firefox）下载失败
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast.success("已导出 CSV");
  };

  const startReview = () => {
    setReviewMode(true);
    setReviewIdx(0);
    setReviewScore(0);
    setReviewAnswers([]);
    setReviewSelected(null);
    setReviewSubmitted(false);
  };

  const endReview = () => {
    setReviewMode(false);
    setReviewIdx(0);
  };

  /** 完成页: 用当前题库重新作答（清进度 + 重置状态，不重新生成） */
  const handleRestartQuiz = () => {
    if (currentDeck) clearProgress(quizProgressKey(currentDeck.id));
    setCurrentIdx(0);
    setSelected(null);
    setSubmitted(false);
    setScore(0);
    setAnswers([]);
    setElapsedSeconds(0);
    setStartTime(new Date()); // 重新计时
    if (adaptive) {
      setTheta(0);
      const first = pickNextAdaptive(quizzes, 0);
      setAdaptiveOrder(first ? [first] : []);
    }
  };

  const handleGenerateRef = useRef<() => void>(() => {});
  // 异步请求竞态保护: 请求序号，仅最新请求的响应可写 state
  const deckReqSeqRef = useRef(0);

  const generationJob = useGenerationJob({
    abortKey: quizAbortKey(docId, subjectId),
    abortRegistry: ACTIVE_QUIZ_ABORTS,
    enabled: !!(sessionId || subjectId),
    resetKey: `${docId ?? "s"}:${subjectId ?? "n"}:${sessionId ?? "n"}`,
    generating,
    trigger: generateTrigger,
    triggerType: "quiz",
    onTrigger: handleGenerateRef,
    onTriggerConsumed,
    onGeneratingChange,
  });
  const { begin: beginGeneration, finish: finishGeneration, isCurrent, isMounted, cancel: cancelGenerationJob } = generationJob;

  // Timer interval — 低频 5s 心跳，供进度保存/完成页展示（显示由 TimerText 每秒自刷，见 #30）
  useEffect(() => {
    if (!startTime) return;
    timerRef.current = setInterval(() => {
      setElapsedSeconds(Math.floor((Date.now() - startTime.getTime()) / 1000));
    }, 5000);
    return () => {
      if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
    };
  }, [startTime]);

  // Cleanup timer on unmount
  useEffect(() => {
    return () => {
      if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
    };
  }, []);

  const cancelGeneration = () => {
    if (!cancelGenerationJob()) return;
    setLoading(false);
    setIsGenerating(false);
  };

  // Report current quiz context to parent for chat context injection
  useEffect(() => {
    if (reviewMode && wrongQuizzes[reviewIdx]) {
      const q = wrongQuizzes[reviewIdx];
      onContextChange?.(`用户在回顾错题第${reviewIdx + 1}/${wrongQuizzes.length}题: "${q.question}"`);
    } else if (view === "quiz" && quizzes[currentIdx]) {
      const q = quizzes[currentIdx];
      const status = submitted ? (selected === q.answer ? "已答对" : "已答错") : (selected ? "已选择答案" : "未作答");
      onContextChange?.(`用户在测验第${currentIdx + 1}/${quizzes.length}题（${status}）: "${q.question}"`);
    } else if (view === "decks") {
      onContextChange?.("");
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, reviewMode, currentIdx, reviewIdx, selected, submitted, reviewSelected, reviewSubmitted, quizzes.length, wrongQuizzes.length, onContextChange]);

  // Persist quiz progress to localStorage (debounced — not every timer tick)
  // 自适应模式也持久化（顺序 id 序列 + θ），刷新后可恢复
  // #9 修复: 当前题"已选未提交"的 selected 一并入快照，刷新/切走不丢作答
  useEffect(() => {
    if (view === "quiz" && currentDeck && (answers.length > 0 || !isBlankAnswer(selected))) {
      saveProgress(quizProgressKey(currentDeck.id), {
        idx: currentIdx,
        answers,
        selected: isBlankAnswer(selected) ? null : selected,
        elapsed: elapsedSeconds,
        ...(adaptive
          ? { adaptiveOrderIds: adaptiveOrder.map((q) => q.id), theta }
          : {}),
      });
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view, currentDeck, currentIdx, answers, selected, adaptive, adaptiveOrder, theta]);

  // docId 变化时自动重载 deck 列表并回到列表视图；
  // 同时重置全部答题状态，防止切换文档后残留上一个文档的数据（导出串扰/得分残留）
  useEffect(() => {
    setView("decks");
    setQuizzes([]);
    setAnswers([]);
    setScore(0);
    setCurrentIdx(0);
    setSelected(null);
    setSubmitted(false);
    setCurrentDeck(null);
    setReviewMode(false);
    setReviewIdx(0);
    setReviewScore(0);
    setReviewAnswers([]);
    setReviewSelected(null);
    setReviewSubmitted(false);
    setManageMode(false);
    setAdaptive(false);
    setTheta(0);
    setAdaptiveOrder([]);
    setStartTime(null);
    setElapsedSeconds(0);
    if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
  }, [docId, subjectId]);

  /** 打开卡组并恢复答题进度 */
  const enterDeck = async (deck: DeckRecord) => {
    const seq = ++deckReqSeqRef.current;
    setCurrentDeck(deck);
    setLoading(true);
    // Reset timer
    setStartTime(null);
    setElapsedSeconds(0);
    if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
    try {
      const loaded = await listQuizzesByDeck(deck.id);
      if (seq !== deckReqSeqRef.current) return; // 竞态: 已有更新的请求
      setQuizzes(loaded);
      const key = quizProgressKey(deck.id);

      // 自适应模式: 优先恢复历史进度（顺序 id 序列 + θ），否则从中间难度起步
      if (adaptive) {
        const saved = loadProgress<{ idx: number; answers: { quizId: number; selectedAnswer: string; correct: boolean }[]; selected?: string | null; elapsed: number; adaptiveOrderIds?: number[]; theta?: number }>(key);
        if (saved?.adaptiveOrderIds?.length && (saved.answers.length > 0 || !isBlankAnswer(saved.selected))) {
          const loadedMap = new Map(loaded.map((q) => [q.id, q]));
          const order = saved.adaptiveOrderIds.map((id) => loadedMap.get(id)).filter((q): q is QuizItem => !!q);
          if (order.length > 0) {
            // #22: 按当前题库重判（题库编辑后恢复记录与现状一致）
            const validAnswers = saved.answers
              .filter((a) => loadedMap.has(a.quizId))
              .map((a) => {
                const q = loadedMap.get(a.quizId)!;
                return { ...a, correct: isAnsweredCorrect(q.quizType, q.answer, a.selectedAnswer) };
              });
            // 完成态: 全部题目已答 → 清进度从头开始，避免停留在完成页无法重答
            if (validAnswers.length >= loaded.length) {
              if (saved) clearProgress(key);
              setTheta(0);
              const first = pickNextAdaptive(loaded, 0);
              setAdaptiveOrder(first ? [first] : []);
              setCurrentIdx(0);
              setSelected(null);
              setSubmitted(false);
              setScore(0);
              setAnswers([]);
              setView("quiz");
              setLoading(false);
              return;
            }
            setAdaptiveOrder(order);
            setTheta(saved.theta ?? 0);
            setCurrentIdx(Math.min(saved.idx, order.length - 1));
            setAnswers(validAnswers);
            setScore(validAnswers.filter((a) => a.correct).length);
            if (validAnswers.length > saved.idx && saved.idx < order.length) {
              setSelected(validAnswers[saved.idx].selectedAnswer);
              setSubmitted(true);
            } else if (!isBlankAnswer(saved.selected)) {
              // #9: 恢复"已选未提交"的当前题作答
              setSelected(saved.selected as string);
              setSubmitted(false);
            } else {
              setSelected(null);
              setSubmitted(false);
            }
            if (saved.elapsed > 0) {
              setElapsedSeconds(saved.elapsed);
              setStartTime(new Date(Date.now() - saved.elapsed * 1000));
              toast.info(`已恢复自适应进度（已用时 ${formatElapsed(saved.elapsed)}）`);
            } else {
              toast.info("已恢复上次自适应学习进度");
            }
            setView("quiz");
            setLoading(false);
            return;
          }
        }
        // 无进度: 从中间难度起步
        setTheta(0);
        const first = pickNextAdaptive(loaded, 0);
        setAdaptiveOrder(first ? [first] : []);
        setCurrentIdx(0);
        setSelected(null);
        setSubmitted(false);
        setScore(0);
        setAnswers([]);
        setView("quiz");
        setLoading(false);
        return;
      }

      // Attempt to restore saved progress
      const saved = loadProgress<{ idx: number; answers: { quizId: number; selectedAnswer: string; correct: boolean }[]; selected?: string | null; elapsed: number }>(key);
      let restored = false;
      if (saved && saved.idx >= 0 && saved.idx < loaded.length && saved.answers.length <= loaded.length) {
        // 恢复时按当前题库重判（#22: 题库编辑后恢复记录与现状一致）
        const loadedMap = new Map(loaded.map((q) => [q.id, q]));
        const validAnswers = saved.answers
          .filter((a) => loadedMap.has(a.quizId))
          .map((a) => {
            const q = loadedMap.get(a.quizId)!;
            return { ...a, correct: isAnsweredCorrect(q.quizType, q.answer, a.selectedAnswer) };
          });
        // 题库部分删除时仍恢复有效部分（修复原先整份丢弃的问题）
        // #9: 无已提交答案但存在"已选未提交"时也恢复
        if (validAnswers.length >= loaded.length) {
          // 完成态: 全部题目已答（保存失败/竞态残留的完成快照），清进度从头作答，
          // 避免再次进入时停留在完成页无法重新答题
          if (saved) clearProgress(key);
          setCurrentIdx(0);
          setSelected(null);
          setSubmitted(false);
          setScore(0);
          setAnswers([]);
          restored = true;
        } else if (validAnswers.length > 0 || !isBlankAnswer(saved.selected)) {
          setCurrentIdx(Math.min(saved.idx, Math.max(0, validAnswers.length)));
          setAnswers(validAnswers);
          setScore(validAnswers.filter((a) => a.correct).length);

          // Restore current question state
          if (validAnswers.length > saved.idx) {
            const currentAnswer = validAnswers[saved.idx];
            setSelected(currentAnswer.selectedAnswer);
            setSubmitted(true);
          } else if (!isBlankAnswer(saved.selected)) {
            // #9: 恢复"已选未提交"的当前题作答
            setSelected(saved.selected as string);
            setSubmitted(false);
          } else {
            setSelected(null);
            setSubmitted(false);
          }

          // Restore elapsed time
          if (saved.elapsed > 0) {
            setElapsedSeconds(saved.elapsed);
            setStartTime(new Date(Date.now() - saved.elapsed * 1000));
            toast.info(`已恢复进度（已用时 ${formatElapsed(saved.elapsed)}）`);
          } else {
            toast.info("已恢复上次学习进度");
          }

          restored = true;
        }
      }
      if (!saved || !restored) {
        if (saved) clearProgress(key);
        setCurrentIdx(0);
        setSelected(null);
        setSubmitted(false);
        setScore(0);
        setAnswers([]);
      }

      setView("quiz");
    } catch { toast.error("加载测试题失败"); }
    setLoading(false);
  };


  /** 生成后自动加载列表并进入最新 Deck */
  const handleGenerate = async () => {
    if (!subjectId && !docId) { toast.error("文档尚未处理完成，请稍后再试"); return; }
    const controller = beginGeneration();
    if (!controller) return;
    setLoading(true);
    setIsGenerating(true);
    let failed = false;
    try {
      if (subjectId) {
        await generateApi(undefined, undefined, undefined, controller.signal, undefined, undefined, undefined, subjectId);
      } else {
        await generateApi(docId ?? undefined, docUuid ?? undefined, sessionId ?? undefined, controller.signal, sectionContext || undefined, startChunk, endChunk);
      }
      if (!isCurrent(controller)) return; // 过期回调（新一轮生成已取代）
      onGenerated?.(); // 缓存层：completedSteps 更新（跨挂载仍生效）
      if (!isMounted()) return; // 视图层更新只对挂载中的实例生效
      const fresh = await listDecks(docId ?? undefined, "QUIZ", subjectId ?? undefined, !!subjectId);
      if (!isMounted() || !isCurrent(controller)) return;
      queryClient.setQueryData<QuizOverview>(quizKey, (prev) =>
        prev ? { ...prev, decks: fresh } : { decks: fresh, attempts: EMPTY_ATTEMPTS, weakness: EMPTY_WEAKNESS },
      );
      let totalQuestions = 0;
      if (fresh.length > 0) {
        setCurrentDeck(fresh[0]);
        const loaded = await listQuizzesByDeck(fresh[0].id);
        setQuizzes(loaded);
        totalQuestions = loaded.length;
      }
      setResultStats({ questionCount: totalQuestions, deckCount: fresh.length });
      setShowResultCard(true);
    } catch (err) {
      if (isCurrent(controller) && (err as Error).name !== "AbortError") {
        failed = true;
        toast.error("测试题生成失败");
      }
    } finally {
      if (finishGeneration(controller, { failed })) {
        onTriggerConsumed?.(); // 成功/失败都消费，杜绝残留
        if (isMounted()) {
          setLoading(false);
          setIsGenerating(false);
        }
      }
    }
  };
  /**
   * 错题本单题变式：复用整组生成的同一生命周期（begin/finish、sessionCache generating、
   * 跨挂载注册表取消、重复触发提示）。完成后刷新卡组并直接打开新卡组进入答题评分流程。
   */
  const runVariation = async (quizId: number) => {
    if (!docId || subjectId) return; // 变式仅文档模式
    const controller = beginGeneration();
    if (!controller) return;
    setIsGenerating(true);
    let failed = false;
    try {
      const created = await generateQuizVariations({ docId, errorQuizIds: [quizId], signal: controller.signal });
      if (!isCurrent(controller)) return; // 已取消或被新一轮取代
      onGenerated?.(); // 缓存层：completedSteps 更新（跨挂载仍生效）
      if (!isMounted()) return; // 视图层只对挂载中的实例生效
      const fresh = await listDecks(docId, "QUIZ");
      if (!isMounted() || !isCurrent(controller)) return;
      queryClient.setQueryData<QuizOverview>(quizKey, (prev) =>
        prev ? { ...prev, decks: fresh } : { decks: fresh, attempts: EMPTY_ATTEMPTS, weakness: EMPTY_WEAKNESS },
      );
      const deckId = variationDeckId(created);
      const target = deckId != null ? fresh.find((d) => d.id === deckId) : undefined;
      if (!target) throw new Error("变式题卡组未找到");
      setShowErrorBook(false);
      await enterDeck(target);
      toast.success("变式题已生成，开始作答");
    } catch (err) {
      if (isCurrent(controller) && (err as Error).name !== "AbortError") {
        failed = true;
        toast.error("变式题生成失败，请稍后重试");
      }
    } finally {
      if (finishGeneration(controller, { failed })) {
        onTriggerConsumed?.();
        if (isMounted()) setIsGenerating(false);
      }
    }
  };

  handleGenerateRef.current = handleGenerate;

  // 生成任务在本视图卸载期间完成时（缓存 generating 翻转）→ 自动刷新题组列表
  const prevGeneratingRef = useRef(generating);
  useEffect(() => {
    const was = prevGeneratingRef.current;
    prevGeneratingRef.current = generating;
    if (was && !generating) reloadDecks();
  }, [generating, reloadDecks]);

  const handleDeleteDeck = async (e: React.MouseEvent, deckId: number) => {
    e.stopPropagation();
    if (!await confirm({ title: "删除测验组", description: "确定删除该测验组？组内所有题目将被删除且无法恢复。", confirmLabel: "删除", destructive: true })) return;
    try {
      await deleteDeck(deckId);
      queryClient.setQueryData<QuizOverview>(quizKey, (prev) =>
        prev ? { ...prev, decks: prev.decks.filter((d) => d.id !== deckId) } : prev,
      );
      toast.success("测试题组已删除");
    } catch { toast.error("删除失败"); }
  };

  const handleSelect = (opt: string) => {
    if (submitted) return;
    const quiz = adaptive ? adaptiveOrder[currentIdx] : quizzes[currentIdx];
    if (quiz?.quizType === "MULTI") {
      // Multi-select toggle: comma-separated
      setSelected((prev) => {
        const current = prev || "";
        const arr = current ? current.split(",").filter(Boolean) : [];
        const idx = arr.indexOf(opt);
        if (idx >= 0) arr.splice(idx, 1);
        else arr.push(opt);
        return arr.join(",");
      });
    } else {
      setSelected(opt);
    }
    if (!startTime) setStartTime(new Date());
  };

  const handleSubmit = () => {
    // 空答案/纯空白不可提交
    if (isBlankAnswer(selected) || submitted || !docId) return;
    setSubmitted(true);
    const quiz = adaptive ? adaptiveOrder[currentIdx] : quizzes[currentIdx];
    const isCorrect = quiz ? isAnsweredCorrect(quiz.quizType, quiz.answer, selected) : false;
    if (isCorrect) setScore((s) => s + 1);
    // 自适应模式: 更新 θ 并挑选下一题 (答对 +0.3 升难度, 答错 -0.3 降难度)
    if (quiz && adaptive) {
      const nextTheta = Math.max(-2, Math.min(2, theta + (isCorrect ? 0.3 : -0.3)));
      setTheta(nextTheta);
      const usedIds = new Set(adaptiveOrder.map((q) => q.id));
      const remaining = quizzes.filter((q) => !usedIds.has(q.id));
      const next = pickNextAdaptive(remaining, nextTheta);
      if (next) setAdaptiveOrder((prev) => [...prev, next]);
    }
    if (quiz) {
      const newAnswer = { quizId: quiz.id, selectedAnswer: selected!, correct: !!isCorrect };
      const newAnswers = [...answers, newAnswer];
      setAnswers(newAnswers);
      // 最后一题提交时停止计时并保存答题记录
      if (currentIdx >= quizzes.length - 1) {
        if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
        // 停止计时时精确刷新用时（低频 5s 心跳的近似值校准）
        if (startTime) setElapsedSeconds(Math.floor((Date.now() - startTime.getTime()) / 1000));
        const correctCount = newAnswers.filter((a) => a.correct).length;
        // 先保存成功再清进度 — 失败时保留 localStorage 供重试，避免数据丢失
        saveQuizAttempt({
          docId: docId ?? undefined, // 学科级卡组答题无 docId，后端按 deck 归属学科
          deckId: currentDeck!.id,
          totalQuestions: quizzes.length,
          correctCount,
          scorePercent: Math.round((correctCount / quizzes.length) * 100),
          answerDetails: JSON.stringify(newAnswers),
          attemptType: "QUIZ",
        }).then(() => {
          if (currentDeck) clearProgress(quizProgressKey(currentDeck.id));
          track({ type: "complete_quiz", docId, score: correctCount, total: quizzes.length });
          reloadDecks();
          // 自动触发 Agent 诊断（#28: 按文档 10 分钟节流，防高频完成时产生重复任务）
          try {
            const planKey = `edumerge_agent_plan_${docId}`;
            const lastPlan = Number(localStorage.getItem(planKey) ?? 0);
            if (Date.now() - lastPlan >= 10 * 60 * 1000) {
              localStorage.setItem(planKey, String(Date.now()));
              fetch('/api/agent/plan', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                credentials: 'same-origin',
                body: JSON.stringify({ trigger: 'quiz_completed' }),
              }).catch(() => { /* silent */ });
            }
          } catch { /* localStorage 不可用时静默跳过节流判定 */ }
        }).catch(() => { toast.error("保存答题记录失败，进度已保留，返回后会自动重试"); });
      }
    }
  };

  const goNext = () => {
    if (currentIdx < quizzes.length - 1) {
      setCurrentIdx((i) => i + 1);
      setSelected(null);
      setSubmitted(false);
    }
  };

  // ═══════════════ 错题本视图 ═══════════════
  if (showErrorBook) {
    return (
      <ErrorBookView
        docId={docId}
        onBack={() => setShowErrorBook(false)}
        onContextChange={onContextChange}
        onGenerateVariation={docId && !subjectId ? (quizId) => { void runVariation(quizId); } : undefined}
        variationBusy={generating || isGenerating}
        onCancelVariation={cancelGeneration}
      />
    );
  }

  // ═══════════════ 主观题练习视图 ═══════════════
  if (showEssay) {
    return <EssayView docId={docId} docUuid={docUuid} sessionId={sessionId} onBack={() => setShowEssay(false)} onContextChange={onContextChange} />;
  }

  // ═══════════════ 全真模考视图 (全屏覆盖) ═══════════════
  if (showExam) {
    return <ExamSimulatorView docId={docId} docUuid={docUuid} sessionId={sessionId} onClose={() => setShowExam(false)} />;
  }

  // ═══════════════ Deck 列表视图 ═══════════════
  if (view === "decks") {
    return (
      <div className="flex flex-col h-full">
        <div className="flex items-center justify-between px-3 sm:px-6 py-2 sm:py-3 border-b bg-muted/20 shrink-0">
          {!embedded && (
            <h2 className="text-xs sm:text-sm font-medium text-foreground/80 flex items-center gap-1.5 sm:gap-2">
              <HelpCircle className="h-3.5 w-3.5 sm:h-4 sm:w-4 text-muted-foreground" />
              测试题组
            </h2>
          )}
          {embedded && <div />}
          <div className="flex items-center gap-1.5 sm:gap-2">
            <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8 border-teal-200 dark:border-teal-800 text-teal-700 dark:text-teal-300 hover:bg-teal-50 dark:hover:bg-teal-950/30" onClick={() => setShowEssay(true)}>
              <PenLine className="h-3.5 w-3.5" />
              主观题练习
            </Button>
            <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8 border-amber-200 dark:border-amber-800 text-amber-700 dark:text-amber-300 hover:bg-amber-50 dark:hover:bg-amber-950/30" onClick={() => setShowErrorBook(true)}>
              <Target className="h-3.5 w-3.5" />
              错题本
            </Button>
            <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8" onClick={() => setShowExam(true)}>
              <Timer className="h-3.5 w-3.5" />
              全真模考
            </Button>
            <Button
              size="sm"
              variant="outline"
              className={cn(
                "rounded-xl gap-1.5 h-8",
                adaptive && "border-primary/40 bg-primary/5 text-primary hover:bg-primary/10",
              )}
              onClick={() => setAdaptive((v) => !v)}
              title="按你的作答动态调整难度: 答对升难度, 答错降难度"
            >
              <Activity className="h-3.5 w-3.5" />
              自适应
            </Button>
            {(quizzes.length > 0 || decks.length > 0) && (
              <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8" onClick={handleExportCSV}>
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
              title="测验已生成"
              stats={[
                { label: "题目数", value: String(resultStats.questionCount) },
                { label: "测验组", value: String(resultStats.deckCount) },
              ]}
              ctaLabel="开始作答"
              onCta={() => {
                setShowResultCard(false);
                if (currentDeck) enterDeck(currentDeck);
              }}
              onRegenerate={handleGenerate}
            />
          </div>
        )}
        <div className="flex-1 overflow-y-auto p-6">
          {decks.length === 0 ? (
            decksError ? (
              <StateBlock
                variant="error"
                title="测验组加载失败"
                description="网络或服务暂时不可用，已有数据不会丢失。"
                onRetry={reloadDecks}
              />
            ) : loading || decksLoading || isGenerating || generating ? (
              /* 生成中只呈现进度卡：不再与空状态说明文案同时出现（同一件事说两遍） */
              <div className="flex flex-col items-center justify-center h-full gap-6 text-muted-foreground">
                <GenerationProgress
                  phases={QUIZ_PHASES}
                  title="正在生成测试题"
                  status="running"
                  etaHint="预计 1-3 分钟；期间可自由切换步骤，生成在后台继续"
                  onCancel={isGenerating ? cancelGeneration : undefined}
                />
              </div>
            ) : (
              <div className="flex flex-col items-center justify-center h-full gap-6 text-muted-foreground">
                <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
                  <HelpCircle className="h-7 w-7 text-muted-foreground/40" />
                </div>
                <div className="text-center space-y-1.5">
                  <p className="text-sm font-medium">尚无测试题组</p>
                  <p className="text-xs text-muted-foreground/50 max-w-xs">
                    AI 将从文档中提取核心概念生成测试题，帮助你验证学习效果
                  </p>
                </div>
                <Button onClick={handleGenerate} disabled={!sessionId && !subjectId} className="rounded-xl gap-2 h-10">
                  <Sparkles className="h-4 w-4" />一键生成学习任务
                </Button>
                {subjectId && (
                  <p className="text-xs text-muted-foreground/60 max-w-xs text-center">
                    将创建「学科综合测验」：从本学科全部文档中跨文档出题
                  </p>
                )}
              </div>
            )
          ) : isGenerating ? (
            <GenerationProgress
              phases={QUIZ_PHASES}
              title="正在生成测试题"
              status="running"
                  etaHint="预计 1-3 分钟；期间可自由切换步骤，生成在后台继续"
              onCancel={cancelGeneration}
            />
          ) : (
            <div className="space-y-6 max-w-5xl mx-auto">
              {(() => {
                // 学科模式：学科综合卡组在前，单文档卡组按文档分组在后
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
                    <button
                      type="button"
                      onClick={(e) => handleDeleteDeck(e, deck.id)}
                      className="absolute top-3 right-3 opacity-0 max-md:opacity-100 group-hover:opacity-60 hover:!opacity-100 hover:text-destructive rounded-md min-w-[44px] min-h-[44px] p-2 transition-opacity z-10"
                      title="删除此测试题组"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>

                    <CardContent className="p-5 space-y-2">
                      <div className="flex items-center gap-2">
                        <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-amber-100 dark:bg-amber-900/30">
                          <HelpCircle className="h-4 w-4 text-amber-600 dark:text-amber-400" />
                        </div>
                        <span className="text-[11px] font-medium text-muted-foreground uppercase tracking-wider">QUIZ</span>
                      </div>
                      <p className="text-sm font-medium text-foreground/85 leading-snug pr-6">{deck.title}</p>
                      <div className="flex items-center gap-2">
                        <p className="text-[11px] text-muted-foreground/50">{new Date(deck.createdAt).toLocaleString("zh-CN")}</p>
                        {isNewDeck(deck.createdAt) && (
                          <span className="inline-flex items-center gap-0.5 text-[11px] font-medium text-amber-600 dark:text-amber-400 bg-amber-100 dark:bg-amber-900/30 px-1.5 py-0.5 rounded-md">
                            <Sparkle className="h-2.5 w-2.5" />
                            New
                          </span>
                        )}
                        {/* 薄弱度指示器 */}
                        {(() => {
                          const w = weakness.find((w) => w.deckId === deck.id);
                          if (!w || w.totalQuestions === 0) return null;
                          const color = w.accuracyRate >= 80 ? "bg-teal-500" : w.accuracyRate >= 60 ? "bg-amber-500" : "bg-red-500";
                          const textColor = w.accuracyRate >= 80 ? "text-teal-600 dark:text-teal-400" : w.accuracyRate >= 60 ? "text-amber-600 dark:text-amber-400" : "text-red-600 dark:text-red-400";
                          return (
                            <span className={`inline-flex items-center gap-1 text-[11px] font-medium ${textColor}`}>
                              <span className={`inline-block h-1.5 w-1.5 rounded-full ${color}`} />
                              {w.accuracyRate}%
                            </span>
                          );
                        })()}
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

              {/* 答题历史 */}
              {attempts.length > 0 && (
                <div className="rounded-xl border border-border/50 bg-muted/20 p-4">
                  <h3 className="text-xs font-semibold text-foreground/70 mb-3 flex items-center gap-1.5">
                    <Target className="h-3 w-3" />
                    答题历史
                  </h3>
                  <div className="space-y-1.5">
                    {attempts.slice(0, 10).map((a) => (
                      <div
                        key={a.id}
                        className="flex items-center justify-between rounded-lg px-3 py-2 text-xs bg-background/50"
                      >
                        <span className="text-muted-foreground">
                          {new Date(a.createdAt).toLocaleString("zh-CN")}
                        </span>
                        <span className="text-muted-foreground/60">
                          {a.correctCount}/{a.totalQuestions} 正确
                        </span>
                        <span
                          className={cn(
                            "font-semibold tabular-nums",
                            a.scorePercent >= 80
                              ? "text-teal-600"
                              : a.scorePercent >= 60
                                ? "text-amber-600"
                                : "text-destructive",
                          )}
                        >
                          {Math.round(a.scorePercent)}%
                        </span>
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
        {confirmDialog}
      </div>
    );
  }

  // ═══════════════ 答题详情视图 ═══════════════
  const quiz = reviewMode ? wrongQuizzes[reviewIdx] : (adaptive ? adaptiveOrder[currentIdx] : quizzes[currentIdx]);
  const activeIdx = reviewMode ? reviewIdx : currentIdx;
  const totalItems = reviewMode ? wrongQuizzes.length : quizzes.length;
  const activeSelected = reviewMode ? reviewSelected : selected;
  const activeSubmitted = reviewMode ? reviewSubmitted : submitted;

  const handleReviewSelect = (opt: string) => {
    if (reviewSubmitted) return;
    const q = wrongQuizzes[reviewIdx];
    if (q?.quizType === "MULTI") {
      // 多选 toggle（修复回顾模式多选题只能单选的缺陷）
      setReviewSelected((prev) => {
        const current = prev || "";
        const arr = current ? current.split(",").filter(Boolean) : [];
        const idx = arr.indexOf(opt);
        if (idx >= 0) arr.splice(idx, 1);
        else arr.push(opt);
        return arr.join(",");
      });
    } else {
      setReviewSelected(opt);
    }
  };

  const handleReviewSubmit = () => {
    if (isBlankAnswer(reviewSelected) || reviewSubmitted) return;
    setReviewSubmitted(true);
    const selectedText = reviewSelected as string; // isBlankAnswer 已排除 null/空白
    const isCorrect = quiz ? isAnsweredCorrect(quiz.quizType, quiz.answer, selectedText) : false;
    if (isCorrect) setReviewScore((s) => s + 1);
    if (quiz) {
      const newAnswer = { quizId: quiz.id, selectedAnswer: selectedText, correct: !!isCorrect };
      const newReviewAnswers = [...reviewAnswers, newAnswer];
      setReviewAnswers(newReviewAnswers);
      // 最后一题回顾完成时保存回顾记录（attemptType=REVIEW 与正式测验区分）
      if (reviewIdx >= wrongQuizzes.length - 1 && docId && currentDeck) {
        const correctCount = newReviewAnswers.filter((a) => a.correct).length;
        saveQuizAttempt({
          docId: docId ?? undefined,
          deckId: currentDeck.id,
          totalQuestions: wrongQuizzes.length,
          correctCount,
          scorePercent: Math.round((correctCount / wrongQuizzes.length) * 100),
          answerDetails: JSON.stringify(newReviewAnswers),
          attemptType: "REVIEW",
        }).catch(() => { toast.error("保存回顾记录失败"); });
      }
    }
  };

  const reviewGoNext = () => {
    if (reviewIdx < wrongQuizzes.length - 1) {
      setReviewIdx((i) => i + 1);
      setReviewSelected(null);
      setReviewSubmitted(false);
    }
  };

  const handleSelectOpt = reviewMode ? handleReviewSelect : handleSelect;
  const handleSubmitOpt = reviewMode ? handleReviewSubmit : handleSubmit;
  const handleGoNext = () => {
    if (reviewMode) {
      reviewGoNext();
    } else {
      goNext();
    }
  };

  return (
    <div className="flex flex-col h-full">
      {/* 导航栏 — 可折叠 */}
      <div className="shrink-0 overflow-hidden transition-all duration-300 ease-in-out" style={{ height: navCollapsed ? 0 : "auto" }}>
        <div className="flex items-center gap-2 px-4 py-2 border-b bg-muted/20">
          <Button variant="ghost" size="sm" className="h-7 rounded-lg text-xs gap-1.5" onClick={() => { if (reviewMode) { endReview(); } else { setView("decks"); reloadDecks(); } }}>
            <ArrowLeft className="h-3 w-3" />
            {reviewMode ? "返回成绩" : "返回测试题组"}
          </Button>
          <span className="text-[11px] text-muted-foreground/40">/</span>
          <span className="text-[11px] text-muted-foreground truncate max-w-[200px]">
            {reviewMode ? "错题回顾" : (currentDeck?.title ?? "")}
          </span>
          {!reviewMode && !manageMode && (
            <Button variant="ghost" size="sm" className="h-7 rounded-lg text-xs gap-1.5 ml-auto" onClick={() => setManageMode(true)}>
              管理题目
            </Button>
          )}
          {manageMode && (
            <Button variant="ghost" size="sm" className="h-7 rounded-lg text-xs gap-1.5 ml-auto" onClick={() => setManageMode(false)}>
              返回答题
            </Button>
          )}
          {!reviewMode && !manageMode && answers.length > 0 && (
            <span className="ml-auto text-[11px] text-muted-foreground">得分: {answers.filter((a) => a.correct).length}/{answers.length}</span>
          )}
          {reviewMode && (
            <span className="ml-auto text-[11px] text-muted-foreground">错题 {reviewIdx + 1}/{wrongQuizzes.length}</span>
          )}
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
        <div className="shrink-0 px-3 py-1.5 inline-flex items-center gap-1">
          <button
            type="button"
            onClick={() => { if (reviewMode) { endReview(); } else { setView("decks"); reloadDecks(); } }}
            className="inline-flex items-center justify-center h-7 w-7 rounded-full bg-muted/40 hover:bg-muted/70 backdrop-blur-sm border border-border/30 transition-all duration-200"
            title={reviewMode ? "返回成绩" : "返回测试题组"}
          >
            <ArrowLeft className="h-3 w-3 text-muted-foreground/50 hover:text-foreground transition-colors" />
          </button>
          <button
            type="button"
            onClick={() => setNavCollapsed(false)}
            className="group inline-flex items-center gap-1.5 rounded-full bg-muted/40 hover:bg-muted/70 backdrop-blur-sm border border-border/30 px-3 py-1 transition-all duration-200"
            title="展开导航栏"
          >
            <span className="text-[11px] text-muted-foreground/60 group-hover:text-foreground/80 truncate max-w-[180px] transition-colors">
              {reviewMode ? "错题回顾" : (currentDeck?.title ?? "")}
            </span>
            {!reviewMode && !manageMode && answers.length > 0 && (
              <span className="text-[11px] text-teal-600/60 dark:text-teal-400/60 font-medium">{answers.filter((a) => a.correct).length}/{answers.length}</span>
            )}
            {reviewMode && (
              <span className="text-[11px] text-muted-foreground/40">{reviewIdx + 1}/{wrongQuizzes.length}</span>
            )}
            <ChevronRight className="h-3 w-3 -rotate-90 text-muted-foreground/30 group-hover:text-muted-foreground/60 transition-colors" />
          </button>
        </div>
      )}

      {manageMode ? (
        <div className="flex-1 overflow-y-auto p-6">
          <div className="max-w-3xl mx-auto space-y-3">
            <p className="text-xs text-muted-foreground/60 mb-4">共 {quizzes.length} 道题目，点击编辑修改题目内容</p>
            {quizzes.map((quiz, i) => (
              <Card key={quiz.id ?? i} className="rounded-xl border-border/50 bg-card/80 shadow-sm">
                {editingQuizId === quiz.id ? (
                  <CardContent className="p-4 space-y-2">
                    <textarea value={editQuizForm.question} onChange={e => setEditQuizForm(f => ({...f, question: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="题目" rows={2} />
                    <textarea value={editQuizForm.options} onChange={e => setEditQuizForm(f => ({...f, options: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="每行一个选项" rows={4} />
                    <textarea value={editQuizForm.answer} onChange={e => setEditQuizForm(f => ({...f, answer: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="正确答案（与选项文本完全一致）" rows={2} />
                    <input value={editQuizForm.explanation} onChange={e => setEditQuizForm(f => ({...f, explanation: e.target.value}))}
                      className="w-full rounded-lg border border-border/50 bg-background px-2 py-1 text-xs" placeholder="解析（可选）" />
                    <div className="flex justify-end gap-1">
                      <Button variant="ghost" size="sm" className="h-6 text-xs" onClick={() => setEditingQuizId(null)} disabled={saving}>取消</Button>
                      <Button size="sm" className="h-6 text-xs" disabled={saving} onClick={async () => {
                        setSaving(true);
                        try {
                          await updateQuiz(quiz.id, {
                            question: editQuizForm.question,
                            options: editQuizForm.options.split("\n").filter(o => o.trim()),
                            answer: editQuizForm.answer,
                            explanation: editQuizForm.explanation,
                          });
                          setQuizzes(prev => prev.map(q => q.id === quiz.id ? { ...q, question: editQuizForm.question, options: editQuizForm.options.split("\n").filter(o => o.trim()), answer: editQuizForm.answer, explanation: editQuizForm.explanation } : q));
                          setEditingQuizId(null);
                          toast.success("已保存");
                        } catch { toast.error("保存失败"); }
                        setSaving(false);
                      }}>{saving ? "保存中..." : "保存"}</Button>
                    </div>
                  </CardContent>
                ) : (
                  <CardContent className="p-4">
                    <div className="flex items-start justify-between gap-2">
                      <div className="flex-1 space-y-1">
                        <span className="text-[11px] font-medium text-primary/60 uppercase tracking-wider">Q{i + 1}</span>
                        <p className="text-xs text-foreground/85 leading-relaxed"><MathText text={quiz.question} /></p>
                        <div className="flex flex-wrap gap-1 mt-1">
                          {quiz.options.map((opt, oi) => (
                            <span key={opt} className={`text-[11px] px-1.5 py-0.5 rounded ${opt === quiz.answer ? 'bg-teal-100 dark:bg-teal-900/30 text-teal-700 dark:text-teal-300' : 'bg-muted text-muted-foreground/70'}`}>
                              <span className="font-medium mr-0.5">{String.fromCharCode(65 + oi)}.</span><MathText text={opt} />
                            </span>
                          ))}
                        </div>
                        {quiz.explanation && (
                          <p className="text-[11px] text-muted-foreground/50 mt-1">解析: <MathText text={quiz.explanation} /></p>
                        )}
                      </div>
                      <div className="flex items-center gap-1 shrink-0">
                        <button type="button" onClick={() => {
                          setEditingQuizId(quiz.id);
                          let optionsStr = "";
                          try {
                            const raw = (quiz as unknown as Record<string, unknown>).options;
                            const parsed = typeof raw === "string" ? JSON.parse(raw as string) : raw;
                            optionsStr = Array.isArray(parsed) ? parsed.join("\n") : String(raw ?? "");
                          } catch { optionsStr = String((quiz as unknown as Record<string, unknown>).options ?? ""); }
                          setEditQuizForm({ question: quiz.question, options: optionsStr, answer: quiz.answer, explanation: quiz.explanation ?? "" });
                        }}
                          className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded hover:bg-muted text-muted-foreground/50 hover:text-foreground" title="编辑">
                          <Pencil className="h-3 w-3" />
                        </button>
                        <button type="button" onClick={async () => { if (await confirm({ title: "删除题目", description: "确定删除这道题目？", confirmLabel: "删除", destructive: true })) { deleteQuiz(quiz.id).then(() => { setQuizzes(prev => prev.filter(q => q.id !== quiz.id)); toast.success("已删除"); }).catch(() => toast.error("删除失败")); } }}
                          className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded hover:bg-destructive/10 text-muted-foreground/50 hover:text-destructive" title="删除">
                          <X className="h-3 w-3" />
                        </button>
                      </div>
                    </div>
                  </CardContent>
                )}
              </Card>
            ))}
          </div>
        </div>
      ) : (
      <div className="flex-1 overflow-y-auto">
        {/* 空题库空状态 — 修复进入 0 题 deck 时显示 "1 / 0" 空白页 */}
        {totalItems === 0 && !reviewMode ? (
          <div className="flex h-full flex-col items-center justify-center gap-4 text-muted-foreground">
            <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
              <HelpCircle className="h-7 w-7 text-muted-foreground/40" />
            </div>
            <div className="text-center space-y-1.5">
              <p className="text-sm font-medium">该测验组暂无题目</p>
              <p className="text-xs text-muted-foreground/50">题库可能已被清空，请返回列表重新生成测试题</p>
            </div>
            <Button variant="outline" size="sm" className="rounded-xl h-8" onClick={() => { setView("decks"); reloadDecks(); }}>
              <ArrowLeft className="h-3.5 w-3.5 mr-1.5" />
              返回测试题组
            </Button>
          </div>
        ) : (
        <div className="max-w-2xl mx-auto px-4 py-4 sm:px-6 sm:py-8 space-y-4 sm:space-y-6">
          <div className="flex items-center justify-between text-[11px] text-muted-foreground/50">
            <div className="flex items-center gap-2">
              <span>{activeIdx + 1} / {totalItems}</span>
              {!reviewMode && (
                <span className="inline-flex items-center gap-1 tabular-nums text-muted-foreground/60">
                  <Clock className="h-3 w-3" />
                  <TimerText startTime={startTime} />
                </span>
              )}
            </div>
            <div className="flex items-center gap-2">
              {quiz?.quizType === "FILL_BLANK" && (
                <span className="inline-flex items-center rounded-md bg-blue-50 dark:bg-blue-900/20 px-1.5 py-0.5 text-[11px] font-medium text-blue-700 dark:text-blue-300">填空题</span>
              )}
              {quiz?.quizType === "SINGLE" && (
                <span className="inline-flex items-center rounded-md bg-purple-50 dark:bg-purple-900/20 px-1.5 py-0.5 text-[11px] font-medium text-purple-700 dark:text-purple-300">单选题</span>
              )}
              {quiz?.quizType === "MULTI" && (
                <span className="inline-flex items-center rounded-md bg-amber-50 dark:bg-amber-900/20 px-1.5 py-0.5 text-[11px] font-medium text-amber-700 dark:text-amber-300">多选题</span>
              )}
              {quiz?.quizType === "JUDGE" && (
                <span className="inline-flex items-center rounded-md bg-teal-50 dark:bg-teal-900/20 px-1.5 py-0.5 text-[11px] font-medium text-teal-700 dark:text-teal-300">判断题</span>
              )}
              {adaptive && (
                <span className="inline-flex items-center rounded-md bg-primary/10 px-1.5 py-0.5 text-[11px] font-medium text-primary">
                  自适应 {theta >= 0 ? "+" : ""}{theta.toFixed(1)}
                </span>
              )}
              {quiz?.difficulty && (
                <span
                  className={cn(
                    "inline-flex items-center rounded-md px-1.5 py-0.5 text-[11px] font-medium",
                    quiz.difficulty >= 4
                      ? "bg-orange-50 dark:bg-orange-900/20 text-orange-700 dark:text-orange-300"
                      : "bg-teal-50 dark:bg-teal-900/20 text-teal-700 dark:text-teal-300",
                  )}
                  title={quiz.difficulty >= 4 ? "综合应用：需要跨章节知识整合" : "基础概念：考查单一知识点"}
                >
                  {quiz.difficulty >= 4 ? "综合应用" : "基础概念"}
                </span>
              )}
            </div>
            {reviewMode && <span className="text-amber-500 font-medium">错题回顾</span>}
          </div>

          <Card className="rounded-2xl border-border/60 shadow-sm">
            <CardContent className="p-4 sm:p-6">
              <p className="text-[13px] sm:text-sm leading-relaxed text-foreground/85"><MathText text={quiz?.question} /></p>
            </CardContent>
          </Card>

          {/* 填空题 — 文字输入 */}
          {quiz?.quizType === "FILL_BLANK" ? (
            <div className="space-y-3">
              <div className="flex items-center gap-2">
                <input
                  type="text"
                  value={activeSelected ?? ""}
                  onChange={(e) => handleSelectOpt(e.target.value)}
                  disabled={activeSubmitted}
                  placeholder="输入你的答案..."
                  className={cn(
                    "flex-1 rounded-xl border px-4 py-2.5 text-sm outline-none transition-all",
                    !activeSubmitted && "border-border/60 bg-background focus:border-primary/50 focus:ring-2 focus:ring-primary/10",
                    activeSubmitted && isAnswerMatch(activeSelected ?? "", quiz?.answer ?? "") && "border-teal-500 bg-teal-50 dark:bg-teal-950/20",
                    activeSubmitted && !isAnswerMatch(activeSelected ?? "", quiz?.answer ?? "") && "border-destructive bg-destructive/5",
                  )}
                  onKeyDown={(e) => { if (e.key === "Enter" && !activeSubmitted && activeSelected) handleSubmitOpt(); }}
                  aria-label="填空题答案输入"
                />
              </div>
              {activeSubmitted && (
                <div className={cn(
                  "flex items-center gap-2 rounded-xl px-4 py-3 text-sm",
                  isAnswerMatch(activeSelected ?? "", quiz?.answer ?? "")
                    ? "bg-teal-50 dark:bg-teal-950/20 text-teal-700 dark:text-teal-300"
                    : "bg-destructive/5 text-destructive"
                )}>
                  {isAnswerMatch(activeSelected ?? "", quiz?.answer ?? "")
                    ? <><Check className="h-4 w-4 shrink-0" /><span>正确！</span></>
                    : <><X className="h-4 w-4 shrink-0" /><span>正确答案: <strong><MathText text={quiz?.answer} /></strong></span></>
                  }
                </div>
              )}
            </div>
          ) : quiz?.quizType === "JUDGE" ? (
            /* 判断题 — 正确/错误大按钮 */
            <div className="flex gap-3">
              {["正确", "错误"].map((label) => {
                const isSelected = activeSelected === label;
                const isCorrect = label === quiz?.answer;
                const showResult = activeSubmitted;
                return (
                  <button
                    key={label}
                    type="button"
                    onClick={() => handleSelectOpt(label)}
                    disabled={activeSubmitted}
                    className={cn(
                      "flex-1 py-4 rounded-xl text-sm font-semibold transition-all",
                      !activeSubmitted && "border-2 border-border/60 bg-muted/10 hover:border-primary/30 hover:bg-muted/20",
                      isSelected && !showResult && "border-2 border-primary bg-primary/10 text-primary",
                      showResult && isCorrect && "border-2 border-emerald-400 bg-emerald-50 text-emerald-700 dark:bg-emerald-950/30 dark:text-emerald-400",
                      showResult && isSelected && !isCorrect && "border-2 border-red-400 bg-red-50 text-red-700 dark:bg-red-950/30 dark:text-red-400",
                    )}
                  >
                    {showResult && isCorrect && <Check className="inline h-5 w-5 mr-1" />}
                    {showResult && isSelected && !isCorrect && <X className="inline h-5 w-5 mr-1" />}
                    {label}
                  </button>
                );
              })}
            </div>
          ) : quiz?.quizType === "MULTI" ? (
            /* 多选题 — 多选复选框 */
            <div className="space-y-2">
              {quiz?.options.map((opt, idx) => {
                const correctAnswers = (quiz.answer || "").split(",").map((s: string) => s.trim());
                const selectedAnswers = (activeSelected || "").split(",").map((s: string) => s.trim()).filter(Boolean);
                const isSelected = selectedAnswers.includes(opt);
                const isCorrect = correctAnswers.includes(opt);
                const showResult = activeSubmitted;
                const letter = String.fromCharCode(65 + idx);
                return (
                  <button
                    key={idx}
                    type="button"
                    onClick={() => handleSelectOpt(opt)}
                    disabled={activeSubmitted}
                    className={cn(
                      "w-full text-left rounded-xl border-2 px-4 py-3 text-sm transition-all",
                      !activeSubmitted && "border-border/60 bg-muted/10 hover:border-primary/30 hover:bg-muted/20",
                      isSelected && !showResult && "border-primary bg-primary/5",
                      showResult && isCorrect && "border-emerald-400 bg-emerald-50 dark:bg-emerald-950/30 text-emerald-700 dark:text-emerald-400",
                      showResult && isSelected && !isCorrect && "border-red-400 bg-red-50 dark:bg-red-950/30 text-red-700 dark:text-red-400",
                    )}
                  >
                    <span className="inline-flex items-center gap-3">
                      {isSelected && !showResult && <span className="h-5 w-5 rounded-md border-2 border-primary bg-primary/20 flex items-center justify-center text-xs">✓</span>}
                      {!isSelected && !showResult && <span className="h-5 w-5 rounded-md border-2 border-muted-foreground/25" />}
                      {showResult && isCorrect && <Check className="h-5 w-5 text-emerald-500 shrink-0" />}
                      {showResult && isSelected && !isCorrect && <X className="h-5 w-5 text-red-500 shrink-0" />}
                      <span className="text-muted-foreground text-xs w-7 text-center">{letter}</span>
                      {opt}
                    </span>
                  </button>
                );
              })}
              <p className="text-[11px] text-amber-600 dark:text-amber-400">* 多选题：可勾选多个选项</p>
              {activeSubmitted && quiz && (
                <div className={cn(
                  "flex items-center gap-2 rounded-xl px-4 py-3 text-sm",
                  isMultiCorrect(quiz.answer, activeSelected || "")
                    ? "bg-teal-50 dark:bg-teal-950/20 text-teal-700 dark:text-teal-300"
                    : "bg-destructive/5 text-destructive"
                )}>
                  {isMultiCorrect(quiz.answer, activeSelected || "")
                    ? <><Check className="h-4 w-4 shrink-0" /><span>正确！</span></>
                    : <><X className="h-4 w-4 shrink-0" /><span>正确答案: <strong>{(quiz.answer || "").split(",").map((s: string) => s.trim()).join("、")}</strong></span></>
                  }
                </div>
              )}
            </div>
          ) : (
            /* SINGLE 单选题 — 选项按钮 */
            <div className="space-y-2">
              {quiz?.options.map((opt, idx) => {
                const letter = String.fromCharCode(65 + idx); // A, B, C, D...
                const isSelected = activeSelected === opt;
                const showCorrect = activeSubmitted && opt === quiz.answer;
                const showWrong = activeSubmitted && isSelected && opt !== quiz.answer;
                return (
                  <button
                    key={idx}
                    onClick={() => handleSelectOpt(opt)}
                    disabled={activeSubmitted}
                    className={cn(
                      "w-full text-left px-3 py-2.5 sm:px-4 sm:py-3 rounded-xl border text-[13px] sm:text-sm transition-all",
                      !activeSubmitted && "hover:border-primary/40 hover:bg-muted/40 cursor-pointer",
                      activeSubmitted && "cursor-default",
                      isSelected && !activeSubmitted && "border-primary bg-primary/5",
                      showCorrect && "border-teal-500 bg-teal-50 dark:bg-teal-950/20 text-teal-700 dark:text-teal-300",
                      showWrong && "border-destructive bg-destructive/5 text-destructive",
                      !isSelected && !showCorrect && activeSubmitted && "text-muted-foreground/50"
                    )}
                  >
                    <div className="flex items-center gap-2">
                      <span className={cn(
                        "flex h-5 w-5 shrink-0 items-center justify-center rounded-md text-[11px] font-medium",
                        showCorrect ? "bg-teal-100 dark:bg-teal-900/40 text-teal-700 dark:text-teal-300" :
                        showWrong ? "bg-destructive/10 text-destructive" :
                        isSelected && !activeSubmitted ? "bg-primary/10 text-primary" :
                        "bg-muted text-muted-foreground/60",
                      )}>{letter}</span>
                      {showCorrect && <Check className="h-4 w-4 shrink-0 text-teal-500" />}
                      {showWrong && <X className="h-4 w-4 shrink-0 text-destructive" />}
                      <span><MathText text={opt} /></span>
                    </div>
                  </button>
                );
              })}
            </div>
          )}

          <div className="flex items-center gap-3 pt-2">
            {!activeSubmitted ? (
              <Button className="rounded-xl h-9" disabled={!activeSelected} onClick={handleSubmitOpt}>
                {reviewMode ? "确认答案" : "提交答案"}
              </Button>
            ) : !reviewMode && activeIdx === totalItems - 1 ? (
              /* 正式测验完成 — 成绩卡（峰值时刻给峰值反馈） */
              <div className="w-full animate-fade-in-up">
                <div className="mx-auto max-w-md rounded-2xl border border-teal-500/20 bg-card/80 px-5 py-5 text-center shadow-sm">
                  <p className="text-[11px] font-medium uppercase tracking-[0.2em] text-muted-foreground/50">测验完成</p>
                  <p className="mt-1 text-4xl font-bold tabular-nums text-foreground">
                    {Math.round((score / quizzes.length) * 100)}
                    <span className="text-lg font-semibold text-muted-foreground/60">%</span>
                  </p>
                  <p className="mt-1 text-xs text-muted-foreground/70">
                    答对 {score}/{quizzes.length}
                    {elapsedSeconds > 0 && ` · 用时 ${formatElapsed(elapsedSeconds)}`}
                    {wrongQuizzes.length > 0 && ` · 错题 ${wrongQuizzes.length} 道`}
                  </p>
                  <div className="mt-4 flex flex-wrap items-center justify-center gap-2">
                    {wrongQuizzes.length > 0 && (
                      <Button
                        size="sm"
                        className="rounded-xl gap-1.5 border-amber-200 dark:border-amber-800 text-amber-700 dark:text-amber-300"
                        variant="outline"
                        onClick={startReview}
                      >
                        <Target className="h-3.5 w-3.5" />
                        回顾 {wrongQuizzes.length} 道错题
                      </Button>
                    )}
                    <Button variant="outline" size="sm" className="rounded-xl gap-1.5" onClick={handleRestartQuiz}>
                      <RotateCw className="h-3.5 w-3.5" />
                      重新答题
                    </Button>
                    <Button
                      variant="ghost"
                      size="sm"
                      className="rounded-xl gap-1.5 text-muted-foreground"
                      disabled={isGenerating}
                      onClick={async () => { if (await confirm({ title: "开启新任务", description: "开始新测验将覆盖当前进度，确定继续？", confirmLabel: "继续" })) handleGenerate(); }}
                    >
                      {isGenerating ? <RotateCw className="h-3.5 w-3.5 animate-spin" /> : <Sparkles className="h-3.5 w-3.5" />}
                      开启新任务
                    </Button>
                  </div>
                </div>
              </div>
            ) : (
              <>
                {!reviewMode && (
                  <Button variant="outline" className="rounded-xl h-9" onClick={async () => { if (await confirm({ title: "开启新任务", description: "开始新测验将覆盖当前进度，确定继续？", confirmLabel: "继续" })) handleGenerate(); }} disabled={isGenerating}>
                    {isGenerating ? <RotateCw className="h-3.5 w-3.5 animate-spin mr-1.5" /> : <Sparkles className="h-3.5 w-3.5 mr-1.5" />}
                    开启新任务
                  </Button>
                )}
                {activeIdx < totalItems - 1 && (
                  <Button className="rounded-xl h-9" onClick={handleGoNext}>
                    {reviewMode ? "下一错题" : "下一题"}
                  </Button>
                )}
                {activeIdx === totalItems - 1 && activeSubmitted && reviewMode && (
                  <>
                    <p className="text-sm font-medium text-foreground/80">
                      {`错题完成! 重新正确 ${reviewScore}/${wrongQuizzes.length}`}
                    </p>
                    <Button variant="ghost" size="sm" className="rounded-lg text-xs h-8" onClick={endReview}>
                      返回成绩
                    </Button>
                  </>
                )}
              </>
            )}
          </div>

          {activeSubmitted && quiz?.explanation && (
            <Card className="rounded-2xl border-border/40 bg-muted/10">
              <CardContent className="p-4">
                <span className="text-[11px] font-medium text-muted-foreground/50 uppercase tracking-wider">解析</span>
                <p className="mt-1 text-xs leading-relaxed text-muted-foreground"><MathText text={quiz.explanation} /></p>
              </CardContent>
            </Card>
          )}

          {activeSubmitted && quiz && (
            <div className="pt-1">
              <QuizVerifyBadge
                quizId={quiz.id}
                verifyStatus={quiz.verifyStatus}
                verifyReason={quiz.verifyReason}
                onStatusChange={(status, reason) => {
                  setQuizzes((prev) => prev.map((q) =>
                    q.id === quiz.id ? { ...q, verifyStatus: status, verifyReason: reason } : q,
                  ));
                }}
              />
            </div>
          )}
        </div>
        )}
      </div>
      )}
      {confirmDialog}
    </div>
  );
}
