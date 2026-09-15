"use client";

/**
 * 全真模考组件 — 三层阶段: 配置 → 全屏答题 → 考后报告
 *
 * 阶段流转:
 *   config → POST /exam/sessions → exam (固定全屏)
 *   exam → POST /exam/sessions/{id}/submit → report
 *   report → 再考一次(回config) / 退出(onClose)
 *
 * 判分与选项渲染复用 QuizView 的逻辑, 保持一致性。
 */

import { useState, useEffect, useRef, useCallback } from "react";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { MathText } from "@/components/MathText";
import { cn } from "@/lib/utils";
import { toast } from "sonner";
import {
  GraduationCap,
  ArrowLeft,
  Clock,
  ChevronLeft,
  ChevronRight,
  Flag,
  Check,
  X,
  RotateCw,
  ChevronDown,
  ChevronUp,
  Timer,
  Trash2,
  Loader2,
  History,
} from "lucide-react";
import type { ExamSessionResponse, ExamQuiz, ExamReport } from "@/lib/api";
import { createExamSession, submitExamSession, getExamSession, listExamSessions, deleteExamSession } from "@/lib/api";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";

interface Props {
  docId: number | null;
  docUuid: string | null;
  sessionId: number | null;
  /** 学科模式：组卷范围为学科内全部文档（跨文档全真模考） */
  subjectDocIds?: number[] | null;
  onClose: () => void;
}

// ─── 判分工具函数 (与后端 ExamSimulatorService.scoreOne 一致, 由 answerJudge 提供) ──────
// 说明: 答题阶段不显示对错, 判分在服务端完成; 本地 isAnswerMatch/isMultiCorrect 已移除(死代码)
// 填空题答案模糊匹配 / 多选题匹配 / 空答案判定统一从共享模块导入
import { isBlankAnswer } from "@/lib/answerJudge";

// ─── 格式化 ──────────────────────────────────────────────────

/** 格式化日期为中文短格式 */
function formatDate(dateStr?: string): string {
  if (!dateStr) return "";
  try {
    const d = new Date(dateStr);
    return `${d.getMonth() + 1}月${d.getDate()}日 ${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
  } catch {
    return dateStr;
  }
}

function formatMMSS(totalSeconds: number): string {
  const m = Math.floor(totalSeconds / 60);
  const s = totalSeconds % 60;
  return `${m}:${s.toString().padStart(2, "0")}`;
}

function ratingText(percent: number): string {
  if (percent >= 85) return "优秀";
  if (percent >= 70) return "良好";
  if (percent >= 60) return "一般";
  return "需加强";
}

function ringColor(percent: number): string {
  if (percent >= 85) return "stroke-lime-500";
  if (percent >= 70) return "stroke-primary";
  if (percent >= 60) return "stroke-amber-500";
  return "stroke-destructive";
}

function barColor(rate: number): string {
  if (rate >= 80) return "bg-lime-500";
  if (rate >= 60) return "bg-amber-500";
  return "bg-destructive";
}

function barTextColor(rate: number): string {
  if (rate >= 80) return "text-lime-700 dark:text-lime-400";
  if (rate >= 60) return "text-amber-700 dark:text-amber-400";
  return "text-destructive";
}

// ─── 主组件 ─────────────────────────────────────────────────

export function ExamSimulatorView({ docId, docUuid, sessionId, subjectDocIds = null, onClose }: Props) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  // ── 阶段状态
  const [phase, setPhase] = useState<"config" | "exam" | "report">("config");

  // ── 配置参数
  const [questionCount, setQuestionCount] = useState(20);
  const [timeLimit, setTimeLimit] = useState(30);

  // ── 会话数据
  const [session, setSession] = useState<ExamSessionResponse | null>(null);
  const [quizzes, setQuizzes] = useState<ExamQuiz[]>([]);

  // ── 考试阶段状态
  const [currentIdx, setCurrentIdx] = useState(0);
  const [answersMap, setAnswersMap] = useState<Map<number, string>>(new Map());
  const [marked, setMarked] = useState<Set<number>>(new Set());
  const [remainingSeconds, setRemainingSeconds] = useState(0);
  const timerRef = useRef<ReturnType<typeof setInterval> | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [answerSheetOpen, setAnswerSheetOpen] = useState(false); // 移动端答题卡抽屉

  // ── 报告数据
  const [reportData, setReportData] = useState<ExamSessionResponse | null>(null);

  // ── 创建会话 AbortController (遵循 CLAUDE.md 三重防护)
  const mountedRef = useRef(true);
  const abortRef = useRef<AbortController | null>(null);
  const [creating, setCreating] = useState(false);

  // ── 中断恢复: 本地持久化 + 续考
  const [pendingExam, setPendingExam] = useState<{ sessionId: number; savedAt: number } | null>(null);
  const submittedRef = useRef(false); // 交卷同步锁（防双击/自动+手动并发重复提交）
  const deadlineRef = useRef(0);      // 倒计时目标时间戳（防后台节流导致超时不准）

  // ── 模考历史
  const [history, setHistory] = useState<ExamSessionResponse[]>([]);
  const [historyLoading, setHistoryLoading] = useState(false);
  const [viewingHistoryId, setViewingHistoryId] = useState<number | null>(null);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      // 不 abort — React double-mount 安全
    };
  }, []);

  // ── 本地持久化 key 与工具 ──
  const examProgressKey = (sessionId: number) => `edumerge_exam_progress_${sessionId}`;

  const saveExamProgress = () => {
    if (phase !== "exam" || !session) return;
    try {
      localStorage.setItem(examProgressKey(session.id), JSON.stringify({
        sessionId: session.id,
        answers: Array.from(answersMap.entries()),
        marked: Array.from(marked),
        remainingSeconds,
        savedAt: Date.now(),
      }));
    } catch { /* quota/SSR — ignore */ }
  };

  // 作答/标记/剩余时间变化时轻节流保存（修复刷新/误关丢失进度）
  useEffect(() => {
    if (phase !== "exam" || !session) return;
    const t = setTimeout(saveExamProgress, 300);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [phase, session?.id, answersMap, marked, remainingSeconds]);

  // 扫描进行中的本地考试（进入 config 阶段时检测）
  const scanPendingExam = useCallback(() => {
    try {
      let best: { sessionId: number; savedAt: number } | null = null;
      for (let i = 0; i < localStorage.length; i++) {
        const k = localStorage.key(i);
        if (k && k.startsWith("edumerge_exam_progress_")) {
          const raw = localStorage.getItem(k);
          if (!raw) continue;
          try {
            const data = JSON.parse(raw);
            if (!data?.sessionId) continue;
            if (!best || data.savedAt > best.savedAt) {
              best = { sessionId: data.sessionId, savedAt: data.savedAt };
            }
          } catch { /* corrupt */ }
        }
      }
      setPendingExam(best);
    } catch { /* ignore */ }
  }, []);

  /** 继续上次未完成的模考 */
  const resumePendingExam = async () => {
    if (!pendingExam) return;
    const savedRaw = localStorage.getItem(examProgressKey(pendingExam.sessionId));
    let saved: { answers?: [number, string][]; marked?: number[]; remainingSeconds?: number } | null = null;
    try { saved = savedRaw ? JSON.parse(savedRaw) : null; } catch { /* ignore */ }
    try {
      setCreating(true);
      const detail = await getExamSession(pendingExam.sessionId);
      if (!mountedRef.current) return;
      if (detail.status !== "IN_PROGRESS" || !detail.quizzes?.length) {
        // 服务端已提交/过期 — 清理本地残留
        try { localStorage.removeItem(examProgressKey(pendingExam.sessionId)); } catch { /* ignore */ }
        setPendingExam(null);
        toast.info("上次模考已结束或已过期");
        return;
      }
      setSession(detail);
      setQuizzes(detail.quizzes);
      setCurrentIdx(0);
      setAnswersMap(saved?.answers ? new Map(saved.answers) : new Map());
      setMarked(saved?.marked ? new Set(saved.marked) : new Set());
      // M1: 取本地与服务器权威的最小值，防止关页面期间超时被豁免
      const remain = Math.min(saved?.remainingSeconds ?? Infinity, calcRemainingSeconds(detail));
      setRemainingSeconds(Math.max(0, remain));
      setPhase("exam");
      setPendingExam(null);
      toast.info("已恢复上次模考进度");
    } catch {
      toast.error("恢复模考失败");
    } finally {
      if (mountedRef.current) setCreating(false);
    }
  };

  /** 放弃未完成的模考：删除本地进度 + 服务端会话 */
  const discardPendingExam = async () => {
    if (!pendingExam) return;
    const ok = await confirm({
      title: "放弃上次模考",
      description: "将删除未完成的模考记录，确定放弃？",
      confirmLabel: "放弃",
      destructive: true,
    });
    if (!ok) return;
    try { await deleteExamSession(pendingExam.sessionId); } catch { /* 忽略删除失败 */ }
    try { localStorage.removeItem(examProgressKey(pendingExam.sessionId)); } catch { /* ignore */ }
    setPendingExam(null);
    toast.success("已放弃，记录已清理");
  };

  /** 计算会话剩余秒数（服务端 createdAt + timeLimit） */
  const calcRemainingSeconds = (s: ExamSessionResponse): number => {
    try {
      const created = new Date(s.createdAt).getTime();
      if (!Number.isFinite(created)) return s.timeLimitMinutes * 60;
      const limitMs = (s.timeLimitMinutes || 30) * 60 * 1000;
      return Math.max(0, Math.floor((created + limitMs - Date.now()) / 1000));
    } catch {
      return s.timeLimitMinutes * 60;
    }
  };

  // ── 加载模考历史 (进入 config 阶段时刷新)
  const loadHistory = useCallback(async () => {
    setHistoryLoading(true);
    try {
      const list = await listExamSessions(10);
      if (mountedRef.current) setHistory(list);
    } catch {
      // 历史加载失败不阻塞主流程
    } finally {
      if (mountedRef.current) setHistoryLoading(false);
    }
  }, []);

  useEffect(() => {
    if (phase === "config") {
      loadHistory();
      scanPendingExam();
    }
  }, [phase, loadHistory, scanPendingExam]);

  /** 查看历史模考记录; IN_PROGRESS 会话支持续考 */
  const viewHistory = async (id: number) => {
    if (viewingHistoryId !== null) return;
    setViewingHistoryId(id);
    try {
      const detail = await getExamSession(id);
      if (!mountedRef.current) return;
      // 未完成的模考 → 续考
      if (detail.status === "IN_PROGRESS" && detail.quizzes && detail.quizzes.length > 0) {
        const savedRaw = localStorage.getItem(examProgressKey(id));
        let saved: { answers?: [number, string][]; marked?: number[]; remainingSeconds?: number } | null = null;
        try { saved = savedRaw ? JSON.parse(savedRaw) : null; } catch { /* ignore */ }
        setSession(detail);
        setQuizzes(detail.quizzes);
        setCurrentIdx(0);
        setAnswersMap(saved?.answers ? new Map(saved.answers) : new Map());
        setMarked(saved?.marked ? new Set(saved.marked) : new Set());
        // M1: 取本地与服务器权威的最小值
        setRemainingSeconds(Math.max(0, Math.min(saved?.remainingSeconds ?? Infinity, calcRemainingSeconds(detail))));
        setPhase("exam");
        setPendingExam(null);
        return;
      }
      setReportData(detail);
      setPhase("report");
    } catch {
      toast.error("加载模考记录失败");
    } finally {
      if (mountedRef.current) setViewingHistoryId(null);
    }
  };

  /** 删除历史模考记录 */
  const handleDeleteHistory = async (e: React.MouseEvent, id: number) => {
    e.stopPropagation();
    if (!(await confirm({
      title: "删除模考记录",
      description: "确定删除该次模考记录？删除后无法恢复。",
      confirmLabel: "删除",
      destructive: true,
    }))) return;
    try {
      await deleteExamSession(id);
      setHistory((prev) => prev.filter((h) => h.id !== id));
      toast.success("已删除");
    } catch {
      toast.error("删除失败");
    }
  };

  // ── 清理计时器
  useEffect(() => {
    return () => {
      if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
    };
  }, []);

  // ── 考试阶段 refs (供计时器 submit 回调读取, 避免闭包过期)
  const answersMapRef = useRef(answersMap);
  answersMapRef.current = answersMap;
  const quizzesRef = useRef(quizzes);
  quizzesRef.current = quizzes;
  const sessionRef = useRef(session);
  sessionRef.current = session;

  // ── 开始考试: 创建会话
  const handleStartExam = async () => {
    if (creating) return;
    setCreating(true);
    const controller = new AbortController();
    abortRef.current = controller;
    try {
      const body: { docIds?: number[]; count: number; minutes: number } = {
        count: questionCount,
        minutes: timeLimit,
      };
      if (subjectDocIds && subjectDocIds.length > 0) body.docIds = subjectDocIds;
      else if (docId) body.docIds = [docId];
      const result = await createExamSession(body, controller.signal);
      if (!mountedRef.current || abortRef.current !== controller) return;
      if (!result.quizzes || result.quizzes.length === 0) {
        toast.error("无可用的测验题目，请先生成测验题");
        return;
      }
      setSession(result);
      setQuizzes(result.quizzes!);
      setCurrentIdx(0);
      setAnswersMap(new Map());
      setMarked(new Set());
      setRemainingSeconds(result.timeLimitMinutes * 60);
      deadlineRef.current = Date.now() + result.timeLimitMinutes * 60 * 1000;
      submittedRef.current = false;
      setPhase("exam");
      setPendingExam(null);
    } catch (err) {
      if (!mountedRef.current || abortRef.current !== controller) return;
      if ((err as Error).name !== "AbortError") {
        toast.error("创建模考失败");
      }
    } finally {
      if (abortRef.current === controller) {
        abortRef.current = null;
        setCreating(false);
      }
    }
  };

  // ── 交卷逻辑 (稳定引用, 供计时器到期自动调用)
  const doSubmit = useCallback(async () => {
    const s = sessionRef.current;
    if (!s || submittedRef.current) return;
    submittedRef.current = true; // 同步锁：双击/自动+手动并发时只发一次
    setSubmitting(true);
    try {
      const qs = quizzesRef.current;
      const answers = qs.map((q) => ({
        quizId: q.id,
        selected: answersMapRef.current.get(q.id) ?? "",
      }));
      const result = await submitExamSession(s.id, answers);
      setReportData(result);
      setPhase("report");
      if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
      // 交卷成功后清理本地持久化
      try { localStorage.removeItem(examProgressKey(s.id)); } catch { /* ignore */ }
    } catch {
      toast.error("交卷失败，可稍后重试");
    } finally {
      setSubmitting(false);
      submittedRef.current = false;
    }
  }, []);

  // 稳定 ref 供计时器使用
  const doSubmitRef = useRef(doSubmit);
  doSubmitRef.current = doSubmit;

  // ── 计时器: 基于目标时间戳计算剩余（防后台节流导致超时不准） ──
  useEffect(() => {
    if (phase !== "exam" || !session) return;
    const totalMs = (session.timeLimitMinutes || 30) * 60 * 1000;
    const remainNow = remainingSeconds > 0 ? remainingSeconds : Math.floor(totalMs / 1000);
    deadlineRef.current = Date.now() + remainNow * 1000;

    const tick = () => {
      const remain = Math.max(0, Math.floor((deadlineRef.current - Date.now()) / 1000));
      setRemainingSeconds(remain);
      if (remain <= 0 && !submittedRef.current) {
        if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
        toast.info("时间到，已自动交卷");
        doSubmitRef.current();
      }
    };
    timerRef.current = setInterval(tick, 1000);
    return () => {
      if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [phase, session?.id]);

  // ── 考试阶段操作

  const quiz = quizzes[currentIdx];
  const totalQ = quizzes.length;

  /** 选择答案 (单选/多选/判断/填空) */
  const handleSelectOption = (opt: string) => {
    if (!quiz) return;
    if (quiz.quizType === "MULTI") {
      setAnswersMap((prev) => {
        const next = new Map(prev);
        const current = prev.get(quiz.id) || "";
        const arr = current ? current.split(",").filter(Boolean) : [];
        const idx = arr.indexOf(opt);
        if (idx >= 0) arr.splice(idx, 1);
        else arr.push(opt);
        next.set(quiz.id, arr.join(","));
        return next;
      });
    } else {
      setAnswersMap((prev) => {
        const next = new Map(prev);
        next.set(quiz.id, opt);
        return next;
      });
    }
  };

  const handleFillBlankChange = (value: string) => {
    if (!quiz) return;
    setAnswersMap((prev) => {
      const next = new Map(prev);
      next.set(quiz.id, value);
      return next;
    });
  };

  const toggleMark = () => {
    setMarked((prev) => {
      const next = new Set(prev);
      if (next.has(currentIdx)) next.delete(currentIdx);
      else next.add(currentIdx);
      return next;
    });
  };

  const goTo = (idx: number) => {
    if (idx >= 0 && idx < totalQ) {
      setCurrentIdx(idx);
      // 移动端: 点击题号后关闭答题卡
      setAnswerSheetOpen(false);
    }
  };

  const handlePrev = () => goTo(currentIdx - 1);
  const handleNext = () => goTo(currentIdx + 1);

  /** 用户主动交卷 */
  const handleSubmitClick = async () => {
    const unanswered = quizzes.filter((q) => {
      const v = answersMap.get(q.id);
      return v == null || isBlankAnswer(v);
    }).length;
    const ok = await confirm({
      title: "确认交卷",
      description: unanswered > 0
        ? `还有 ${unanswered} 道题未作答，交卷后将无法修改。确定交卷？`
        : "交卷后将无法修改，确定交卷？",
      confirmLabel: "确认交卷",
      destructive: false,
    });
    if (!ok) return;
    doSubmit();
  };

  /** 退出考试 (放弃): 删除服务端会话 + 本地进度，避免堆积 IN_PROGRESS 垃圾 */
  const handleExitExam = async () => {
    const answered = quizzes.filter((q) => {
      const v = answersMap.get(q.id);
      return v != null && !isBlankAnswer(v);
    }).length;
    const ok = await confirm({
      title: "退出考试",
      description: answered > 0
        ? `已作答 ${answered}/${totalQ} 题，退出后将删除本次模考记录，进度无法恢复。确定退出？`
        : "确定退出考试？退出后将删除本次模考记录。",
      confirmLabel: "退出",
      destructive: true,
    });
    if (!ok) return;
    if (timerRef.current) { clearInterval(timerRef.current); timerRef.current = null; }
    // 同步清理服务端会话与本地进度
    if (session) {
      try { await deleteExamSession(session.id); } catch { /* 忽略删除失败 */ }
      try { localStorage.removeItem(examProgressKey(session.id)); } catch { /* ignore */ }
    }
    submittedRef.current = false;
    setPhase("config");
    setSession(null);
    setQuizzes([]);
    setCurrentIdx(0);
    setAnswersMap(new Map());
    setMarked(new Set());
    setRemainingSeconds(0);
    scanPendingExam();
  };

  /** 返回 config 阶段重新配置 */
  const handleRetry = () => {
    submittedRef.current = false;
    setPhase("config");
    setSession(null);
    setQuizzes([]);
    setReportData(null);
    setCurrentIdx(0);
    setAnswersMap(new Map());
    setMarked(new Set());
    setRemainingSeconds(0);
  };

  const isLastFive = remainingSeconds <= 300 && remainingSeconds > 0;

  // ═══════════════ 配置阶段 ═══════════════
  if (phase === "config") {
    const counts = [10, 20, 30];
    const times = [15, 30, 45];
    return (
      <div className="flex flex-col h-full">
        <div className="flex items-center gap-2 px-3 sm:px-6 py-2 sm:py-3 border-b bg-muted/20 shrink-0">
          <Button variant="ghost" size="sm" className="h-8 rounded-lg gap-1.5" onClick={onClose}>
            <ArrowLeft className="h-3.5 w-3.5" />
            返回
          </Button>
          <h2 className="text-sm font-medium text-foreground/80 flex items-center gap-2">
            <GraduationCap className="h-4 w-4 text-muted-foreground" />
            全真模考
          </h2>
        </div>
        <div className="flex-1 overflow-y-auto px-4 py-8">
          <div className="max-w-lg mx-auto space-y-6">
            <Card className="rounded-2xl border-border/60 shadow-sm">
              <CardContent className="p-6 space-y-6">
                <div className="space-y-1.5">
                  <h3 className="text-base font-semibold text-foreground/85">配置模考</h3>
                  <p className="text-xs text-muted-foreground">
                    从你的题库中随机组卷，模拟真实考试节奏。在限定时间内完成答题，考后获得详细分析报告。
                  </p>
                </div>

                {/* 题量选择 */}
                <div className="space-y-2">
                  <label className="text-xs font-medium text-foreground/70">题量</label>
                  <div className="flex gap-2">
                    {counts.map((n) => (
                      <Button
                        key={n}
                        variant={questionCount === n ? "default" : "outline"}
                        size="sm"
                        className="flex-1 rounded-xl h-9 text-sm"
                        onClick={() => setQuestionCount(n)}
                      >
                        {n} 题
                      </Button>
                    ))}
                  </div>
                </div>

                {/* 时长选择 */}
                <div className="space-y-2">
                  <label className="text-xs font-medium text-foreground/70">时长</label>
                  <div className="flex gap-2">
                    {times.map((t) => (
                      <Button
                        key={t}
                        variant={timeLimit === t ? "default" : "outline"}
                        size="sm"
                        className="flex-1 rounded-xl h-9 text-sm"
                        onClick={() => setTimeLimit(t)}
                      >
                        {t} 分钟
                      </Button>
                    ))}
                  </div>
                </div>

                <div className="pt-2 flex gap-3">
                  <Button variant="outline" className="flex-1 rounded-xl h-10" onClick={onClose}>
                    返回
                  </Button>
                  <Button className="flex-1 rounded-xl h-10 gap-2" onClick={handleStartExam} disabled={creating}>
                    {creating ? (
                      <>
                        <RotateCw className="h-4 w-4 animate-spin" />
                        创建中...
                      </>
                    ) : (
                      <>
                        <Timer className="h-4 w-4" />
                        开始考试
                      </>
                    )}
                  </Button>
                </div>
              </CardContent>
            </Card>

            {/* ── 上次未完成模考 ── */}
            {pendingExam && (
              <Card className="rounded-2xl border-amber-200 dark:border-amber-800 bg-amber-50/60 dark:bg-amber-950/20">
                <CardContent className="p-4 space-y-3">
                  <div className="flex items-center gap-2">
                    <Timer className="h-4 w-4 text-amber-600 dark:text-amber-400" />
                    <p className="text-sm font-semibold text-foreground/85">有未完成的模考</p>
                  </div>
                  <p className="text-xs text-muted-foreground">
                    上次模考尚未交卷，你可以继续作答，或放弃并清理记录。
                  </p>
                  <div className="flex gap-2">
                    <Button className="flex-1 rounded-xl h-9 gap-1.5" onClick={resumePendingExam} disabled={creating}>
                      {creating ? <RotateCw className="h-3.5 w-3.5 animate-spin" /> : <Clock className="h-3.5 w-3.5" />}
                      继续考试
                    </Button>
                    <Button variant="outline" className="flex-1 rounded-xl h-9" onClick={discardPendingExam} disabled={creating}>
                      放弃
                    </Button>
                  </div>
                </CardContent>
              </Card>
            )}

            {/* ── 最近模考 ── */}
            <div className="space-y-3">
              <div className="flex items-center justify-between">
                <h3 className="text-sm font-semibold text-foreground/80 flex items-center gap-1.5">
                  <History className="h-3.5 w-3.5 text-muted-foreground/50" />
                  最近模考
                </h3>
                {historyLoading && (
                  <Loader2 className="h-3.5 w-3.5 animate-spin text-muted-foreground/50" />
                )}
              </div>

              {!historyLoading && history.length === 0 ? (
                <p className="text-xs text-muted-foreground/50 text-center py-3 rounded-xl border border-dashed border-border/50">
                  暂无模考记录 — 完成一次模考后，这里会显示历史成绩
                </p>
              ) : (
                <div className="space-y-2">
                  {history.map((h) => {
                    const submitted = h.status === "SUBMITTED";
                    const score = h.scorePercent ?? 0;
                    return (
                      <Card
                        key={h.id}
                        className="rounded-xl border-border/50 cursor-pointer hover:shadow-sm hover:border-border transition-all"
                      >
                        <CardContent className="p-0">
                          <div className="flex items-center gap-3 px-3 py-2.5">
                            {/* 分数徽章 */}
                            <span
                              className={cn(
                                "shrink-0 inline-flex items-center rounded-full border px-2 py-0.5 text-xs font-semibold tabular-nums w-[64px] justify-center",
                                !submitted && "border-border/50 text-muted-foreground/50 bg-muted/30",
                                submitted && score >= 85 && "border-teal-200 dark:border-teal-800 text-teal-600 dark:text-teal-400 bg-teal-50 dark:bg-teal-950/30",
                                submitted && score >= 60 && score < 85 && "border-amber-200 dark:border-amber-800 text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-950/30",
                                submitted && score < 60 && "border-destructive/20 text-destructive bg-destructive/5",
                              )}
                            >
                              {submitted ? `${score}分` : "未完成"}
                            </span>

                            {/* 标题 + 时间 */}
                            <button
                              type="button"
                              className="flex-1 min-w-0 text-left"
                              onClick={() => viewHistory(h.id)}
                              disabled={viewingHistoryId !== null}
                            >
                              <p className="text-xs text-foreground/80 truncate">{h.title}</p>
                              <p className="text-[10px] text-muted-foreground/50 mt-0.5">
                                {formatDate(h.createdAt)}
                                {submitted && ` · 正确 ${(h.answers ?? []).filter((a) => a.correct).length}/${h.totalQuestions}`}
                              </p>
                            </button>

                            {viewingHistoryId === h.id ? (
                              <Loader2 className="h-3.5 w-3.5 animate-spin text-muted-foreground/50 shrink-0" />
                            ) : (
                              <ChevronRight className="h-3.5 w-3.5 text-muted-foreground/30 shrink-0" />
                            )}

                            {/* 删除 */}
                            <button
                              type="button"
                              className="shrink-0 p-1.5 rounded-lg text-muted-foreground/20 hover:text-destructive hover:bg-destructive/5 transition-colors"
                              onClick={(e) => handleDeleteHistory(e, h.id)}
                              aria-label="删除记录"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </button>
                          </div>
                        </CardContent>
                      </Card>
                    );
                  })}
                </div>
              )}
            </div>
          </div>
        </div>
        {confirmDialog}
      </div>
    );
  }

  // ═══════════════ 考试阶段 ═══════════════
  if (phase === "exam" && session) {
    const selectedValue = quiz ? (answersMap.get(quiz.id) ?? "") : "";
    const isAnswered = quiz ? (answersMap.has(quiz.id) && !isBlankAnswer(answersMap.get(quiz.id))) : false;

    // 答题卡题号渲染函数
    const renderAnswerSheetNumbers = () => (
      <div className="grid grid-cols-5 gap-2">
        {quizzes.map((q, i) => {
          const answered = answersMap.has(q.id) && !isBlankAnswer(answersMap.get(q.id));
          const isMarked = marked.has(i);
          const isCurrent = i === currentIdx;
          return (
            <button
              key={q.id}
              type="button"
              onClick={() => goTo(i)}
              className={cn(
                "flex h-8 w-full items-center justify-center rounded-lg text-xs font-medium transition-all",
                answered && !isMarked && "bg-lime-100 dark:bg-lime-900/30 text-lime-700 dark:text-lime-300",
                isMarked && !answered && "bg-amber-100 dark:bg-amber-900/30 text-amber-700 dark:text-amber-300",
                isMarked && answered && "bg-amber-100 dark:bg-amber-900/40 text-amber-700 dark:text-amber-300 border border-amber-400/50",
                !answered && !isMarked && "bg-muted text-muted-foreground/60",
                isCurrent && "ring-2 ring-primary ring-offset-1 dark:ring-offset-card",
              )}
            >
              {i + 1}
            </button>
          );
        })}
      </div>
    );

    return (
      <div className="fixed inset-0 z-50 bg-background flex flex-col">
        {/* 顶部栏 */}
        <div className="h-14 shrink-0 border-b flex items-center px-3 sm:px-4 gap-2 sm:gap-3">
          <Button
            variant="ghost"
            size="sm"
            className="h-8 rounded-lg gap-1.5 text-xs"
            onClick={handleExitExam}
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            <span className="hidden sm:inline">退出考试</span>
          </Button>
          <h2 className="text-xs sm:text-sm font-medium truncate flex-1 text-center">
            {session.title}
          </h2>
          <span
            className={cn(
              "text-sm font-mono tabular-nums shrink-0 flex items-center gap-1",
              isLastFive && "text-destructive animate-pulse",
            )}
          >
            <Clock className={cn("h-3.5 w-3.5", isLastFive && "text-destructive")} />
            {formatMMSS(remainingSeconds)}
          </span>
        </div>

        {/* 主体: 题目 + 桌面端答题卡 */}
        <div className="flex-1 flex min-h-0">
          {/* 题目区域 */}
          <div className="flex-1 flex flex-col min-h-0">
            <div className="flex-1 overflow-y-auto px-4 sm:px-6 py-4 sm:py-6">
              <div className="max-w-2xl mx-auto space-y-4 sm:space-y-6">
                {/* 题目序号与类型 */}
                <div className="flex items-center justify-between text-[11px] text-muted-foreground/50">
                  <span>{currentIdx + 1} / {totalQ}</span>
                  <div className="flex items-center gap-1.5">
                    {quiz?.quizType === "SINGLE" && (
                      <span className="inline-flex items-center rounded-md bg-purple-50 dark:bg-purple-900/20 px-1.5 py-0.5 text-[11px] font-medium text-purple-700 dark:text-purple-300">单选题</span>
                    )}
                    {quiz?.quizType === "MULTI" && (
                      <span className="inline-flex items-center rounded-md bg-amber-50 dark:bg-amber-900/20 px-1.5 py-0.5 text-[11px] font-medium text-amber-700 dark:text-amber-300">多选题</span>
                    )}
                    {quiz?.quizType === "JUDGE" && (
                      <span className="inline-flex items-center rounded-md bg-teal-50 dark:bg-teal-900/20 px-1.5 py-0.5 text-[11px] font-medium text-teal-700 dark:text-teal-300">判断题</span>
                    )}
                    {quiz?.quizType === "FILL_BLANK" && (
                      <span className="inline-flex items-center rounded-md bg-blue-50 dark:bg-blue-900/20 px-1.5 py-0.5 text-[11px] font-medium text-blue-700 dark:text-blue-300">填空题</span>
                    )}
                    {quiz?.difficulty && (
                      <span className={cn(
                        "inline-flex items-center rounded-md px-1.5 py-0.5 text-[11px] font-medium",
                        quiz.difficulty >= 4
                          ? "bg-orange-50 dark:bg-orange-900/20 text-orange-700 dark:text-orange-300"
                          : "bg-teal-50 dark:bg-teal-900/20 text-teal-700 dark:text-teal-300",
                      )}>
                        {quiz.difficulty >= 4 ? "综合应用" : "基础概念"}
                      </span>
                    )}
                  </div>
                </div>

                {/* 题干 */}
                <Card className="rounded-2xl border-border/60 shadow-sm">
                  <CardContent className="p-4 sm:p-6">
                    <p className="text-[13px] sm:text-sm leading-relaxed text-foreground/85"><MathText text={quiz?.question} /></p>
                  </CardContent>
                </Card>

                {/* 选项渲染 — 仅标记选中, 不显示对错 */}
                {quiz?.quizType === "FILL_BLANK" ? (
                  <div className="space-y-3">
                    <Input
                      type="text"
                      value={selectedValue}
                      onChange={(e) => handleFillBlankChange(e.target.value)}
                      placeholder="输入你的答案..."
                      className="rounded-xl h-11 text-sm"
                    />
                  </div>
                ) : quiz?.quizType === "JUDGE" ? (
                  <div className="flex gap-3">
                    {["正确", "错误"].map((label) => {
                      const isSelected = selectedValue === label;
                      return (
                        <button
                          key={label}
                          type="button"
                          onClick={() => handleSelectOption(label)}
                          className={cn(
                            "flex-1 py-4 rounded-xl text-sm font-semibold transition-all border-2",
                            isSelected
                              ? "border-primary bg-primary/10 text-primary"
                              : "border-border/60 bg-muted/10 hover:border-primary/30 hover:bg-muted/20",
                          )}
                        >
                          {label}
                        </button>
                      );
                    })}
                  </div>
                ) : quiz?.quizType === "MULTI" ? (
                  <div className="space-y-2">
                    {quiz?.options.map((opt, idx) => {
                      const selectedAnswers = selectedValue ? selectedValue.split(",").map((s: string) => s.trim()).filter(Boolean) : [];
                      const isSelected = selectedAnswers.includes(opt);
                      const letter = String.fromCharCode(65 + idx);
                      return (
                        <button
                          key={idx}
                          type="button"
                          onClick={() => handleSelectOption(opt)}
                          className={cn(
                            "w-full text-left rounded-xl border-2 px-4 py-3 text-sm transition-all",
                            isSelected
                              ? "border-primary bg-primary/5"
                              : "border-border/60 bg-muted/10 hover:border-primary/30 hover:bg-muted/20",
                          )}
                        >
                          <span className="inline-flex items-center gap-3">
                            {isSelected ? (
                              <span className="h-5 w-5 rounded-md border-2 border-primary bg-primary/20 flex items-center justify-center text-xs text-primary">✓</span>
                            ) : (
                              <span className="h-5 w-5 rounded-md border-2 border-muted-foreground/25" />
                            )}
                            <span className="text-muted-foreground text-xs w-7 text-center">{letter}</span>
                            <MathText text={opt} />
                          </span>
                        </button>
                      );
                    })}
                    <p className="text-[11px] text-amber-600 dark:text-amber-400">* 多选题：可勾选多个选项</p>
                  </div>
                ) : (
                  /* SINGLE — 单选题 */
                  <div className="space-y-2">
                    {quiz?.options.map((opt, idx) => {
                      const letter = String.fromCharCode(65 + idx);
                      const isSelected = selectedValue === opt;
                      return (
                        <button
                          key={opt}
                          type="button"
                          onClick={() => handleSelectOption(opt)}
                          className={cn(
                            "w-full text-left px-3 py-2.5 sm:px-4 sm:py-3 rounded-xl border text-[13px] sm:text-sm transition-all",
                            isSelected
                              ? "border-primary bg-primary/5"
                              : "border-border/60 hover:border-primary/40 hover:bg-muted/40",
                          )}
                        >
                          <div className="flex items-center gap-2">
                            <span className={cn(
                              "flex h-5 w-5 shrink-0 items-center justify-center rounded-md text-[11px] font-medium",
                              isSelected ? "bg-primary/10 text-primary" : "bg-muted text-muted-foreground/60",
                            )}>{letter}</span>
                            <span><MathText text={opt} /></span>
                          </div>
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>
            </div>
          </div>

          {/* 桌面端答题卡侧边栏 */}
          <div className="hidden lg:flex flex-col w-64 shrink-0 border-l bg-card">
            <div className="px-4 py-3 border-b">
              <span className="text-xs font-semibold text-foreground/70">答题卡</span>
              <span className="ml-2 text-[11px] text-muted-foreground">
                {quizzes.filter((q) => answersMap.has(q.id) && !isBlankAnswer(answersMap.get(q.id))).length}/{totalQ}
              </span>
            </div>
            <div className="flex-1 overflow-y-auto p-4">
              {renderAnswerSheetNumbers()}
            </div>
            <div className="p-4 border-t space-y-2">
              <div className="flex gap-1.5 text-[11px] text-muted-foreground flex-wrap">
                <span className="inline-flex items-center gap-0.5"><span className="w-2.5 h-2.5 rounded-sm bg-lime-100 dark:bg-lime-900/30" /> 已答</span>
                <span className="inline-flex items-center gap-0.5"><span className="w-2.5 h-2.5 rounded-sm bg-amber-100 dark:bg-amber-900/30" /> 标记</span>
                <span className="inline-flex items-center gap-0.5"><span className="w-2.5 h-2.5 rounded-sm bg-muted" /> 未答</span>
              </div>
              <Button className="w-full rounded-xl" onClick={handleSubmitClick} disabled={submitting}>
                {submitting ? "交卷中..." : "交卷"}
              </Button>
            </div>
          </div>
        </div>

        {/* 移动端答题卡: 折叠面板 */}
        <div className="lg:hidden shrink-0 border-t">
          <button
            type="button"
            onClick={() => setAnswerSheetOpen((v) => !v)}
            className="w-full flex items-center justify-between px-4 py-2 text-xs text-muted-foreground hover:bg-muted/30"
          >
            <span className="flex items-center gap-2">
              <span className="font-medium">答题卡</span>
              <span>
                {quizzes.filter((q) => answersMap.has(q.id) && !isBlankAnswer(answersMap.get(q.id))).length}/{totalQ} 已答
              </span>
            </span>
            {answerSheetOpen ? <ChevronDown className="h-3.5 w-3.5" /> : <ChevronUp className="h-3.5 w-3.5" />}
          </button>
          {answerSheetOpen && (
            <div className="px-4 pb-3 pt-1">
              {renderAnswerSheetNumbers()}
              <div className="flex gap-1.5 text-[11px] text-muted-foreground mt-3 flex-wrap">
                <span className="inline-flex items-center gap-0.5"><span className="w-2.5 h-2.5 rounded-sm bg-lime-100 dark:bg-lime-900/30" /> 已答</span>
                <span className="inline-flex items-center gap-0.5"><span className="w-2.5 h-2.5 rounded-sm bg-amber-100 dark:bg-amber-900/30" /> 标记</span>
                <span className="inline-flex items-center gap-0.5"><span className="w-2.5 h-2.5 rounded-sm bg-muted" /> 未答</span>
              </div>
            </div>
          )}
        </div>

        {/* 底部操作栏 */}
        <div className="h-14 shrink-0 border-t flex items-center justify-between px-3 sm:px-4 gap-2">
          <Button variant="outline" size="sm" className="rounded-xl h-8 gap-1" onClick={handlePrev} disabled={currentIdx === 0}>
            <ChevronLeft className="h-3.5 w-3.5" />
            上一题
          </Button>
          <div className="flex items-center gap-2">
            <Button
              variant="outline"
              size="sm"
              className={cn(
                "rounded-xl h-8 gap-1.5",
                marked.has(currentIdx) && "border-amber-300 dark:border-amber-700 text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-950/20",
              )}
              onClick={toggleMark}
            >
              <Flag className={cn("h-3.5 w-3.5", marked.has(currentIdx) && "fill-amber-400")} />
              <span className="hidden sm:inline">{marked.has(currentIdx) ? "已标记" : "标记"}</span>
            </Button>
            {/* 移动端交卷按钮 */}
            <Button
              size="sm"
              className="rounded-xl h-8 lg:hidden"
              onClick={handleSubmitClick}
              disabled={submitting}
            >
              {submitting ? "..." : "交卷"}
            </Button>
          </div>
          <Button variant="outline" size="sm" className="rounded-xl h-8 gap-1" onClick={handleNext} disabled={currentIdx >= totalQ - 1}>
            下一题
            <ChevronRight className="h-3.5 w-3.5" />
          </Button>
        </div>

        {confirmDialog}
      </div>
    );
  }

  // ═══════════════ 报告阶段 ═══════════════
  if (phase === "report" && reportData) {
    const report: ExamReport | undefined = reportData.report;
    const scorePercent = reportData.scorePercent ?? 0;
    const answersList = reportData.answers ?? [];

    // 弱点题目: 从 report.weakQuizzes + answers 交叉获取 yourAnswer
    const weakQuizzes = (report?.weakQuizzes ?? []).map((w) => {
      const ans = answersList.find((a) => a.quizId === w.quizId);
      return { ...w, yourAnswer: w.yourAnswer || (ans?.selected ?? "") };
    });

    // ScoreRing SVG
    const ringR = 54;
    const circumference = 2 * Math.PI * ringR;
    const offset = circumference - (Math.min(scorePercent, 100) / 100) * circumference;

    return (
      <div className="flex flex-col h-full">
        <div className="flex items-center gap-2 px-3 sm:px-6 py-2 sm:py-3 border-b bg-muted/20 shrink-0">
          <Button variant="ghost" size="sm" className="h-8 rounded-lg gap-1.5" onClick={onClose}>
            <ArrowLeft className="h-3.5 w-3.5" />
            退出
          </Button>
          <h2 className="text-sm font-medium text-foreground/80 flex items-center gap-2">
            <GraduationCap className="h-4 w-4 text-muted-foreground" />
            模考报告
          </h2>
          <span className="ml-auto text-[11px] text-muted-foreground">{session?.title}</span>
        </div>

        <div className="flex-1 overflow-y-auto px-4 py-8">
          <div className="max-w-3xl mx-auto space-y-8">
            {/* 总分环 */}
            <div className="flex flex-col items-center gap-4">
              <div className="relative w-36 h-36">
                <svg viewBox="0 0 120 120" className="w-full h-full -rotate-90">
                  <circle cx="60" cy="60" r={ringR} fill="none" strokeWidth="8" className="stroke-muted" />
                  <circle
                    cx="60"
                    cy="60"
                    r={ringR}
                    fill="none"
                    strokeWidth="8"
                    strokeLinecap="round"
                    className={ringColor(scorePercent)}
                    strokeDasharray={circumference}
                    strokeDashoffset={offset}
                    style={{ transition: "stroke-dashoffset 0.8s ease" }}
                  />
                </svg>
                <div className="absolute inset-0 flex flex-col items-center justify-center">
                  <span className="text-3xl font-bold tabular-nums text-foreground">{Math.round(scorePercent)}</span>
                  <span className="text-xs text-muted-foreground">分</span>
                </div>
              </div>
              <span className={cn("text-lg font-semibold", {
                "text-lime-600 dark:text-lime-400": scorePercent >= 85,
                "text-primary": scorePercent >= 70 && scorePercent < 85,
                "text-amber-600 dark:text-amber-400": scorePercent >= 60 && scorePercent < 70,
                "text-destructive": scorePercent < 60,
              })}>
                {ratingText(scorePercent)}
              </span>
              <p className="text-xs text-muted-foreground text-center">
                共 {reportData.totalQuestions} 题，正确 {(answersList).filter((a) => a.correct).length} 题
              </p>
            </div>

            {/* 题型正确率 */}
            {report?.typeBreakdown && report.typeBreakdown.length > 0 && (
              <div className="space-y-4">
                <h3 className="text-sm font-semibold text-foreground/80">题型正确率</h3>
                <div className="space-y-3">
                  {report.typeBreakdown.map((t) => (
                    <div key={t.type} className="space-y-1.5">
                      <div className="flex items-center justify-between text-xs">
                        <span className="text-foreground/70">{t.label}</span>
                        <span className={cn("font-semibold tabular-nums", barTextColor(t.rate))}>
                          {t.correct}/{t.total} ({Math.round(t.rate)}%)
                        </span>
                      </div>
                      <div className="h-2 rounded-full bg-muted overflow-hidden">
                        <div
                          className={cn("h-full rounded-full transition-all duration-500", barColor(t.rate))}
                          style={{ width: `${Math.max(t.rate, 2)}%` }}
                        />
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* 知识点正确率 */}
            {report?.deckBreakdown && report.deckBreakdown.length > 0 && (
              <div className="space-y-4">
                <h3 className="text-sm font-semibold text-foreground/80">知识点正确率</h3>
                <div className="space-y-3">
                  {report.deckBreakdown.map((d) => (
                    <div key={d.deckId} className="space-y-1.5">
                      <div className="flex items-center justify-between text-xs">
                        <span className="text-foreground/70 truncate flex-1 mr-2">{d.deckTitle}</span>
                        <span className={cn("font-semibold tabular-nums shrink-0", barTextColor(d.rate))}>
                          {d.correct}/{d.total} ({Math.round(d.rate)}%)
                        </span>
                      </div>
                      <div className="h-2 rounded-full bg-muted overflow-hidden">
                        <div
                          className={cn("h-full rounded-full transition-all duration-500", barColor(d.rate))}
                          style={{ width: `${Math.max(d.rate, 2)}%` }}
                        />
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* 错题回顾 */}
            {weakQuizzes.length > 0 && (
              <div className="space-y-4">
                <h3 className="text-sm font-semibold text-foreground/80">
                  错题回顾 ({weakQuizzes.length} 题)
                </h3>
                <div className="space-y-3">
                  {weakQuizzes.map((w, i) => (
                    <WeakQuizCard key={w.quizId} item={w} defaultOpen={i < 3} />
                  ))}
                </div>
              </div>
            )}

            {/* 建议 */}
            {report?.suggestions && report.suggestions.length > 0 && (
              <div className="space-y-4">
                <h3 className="text-sm font-semibold text-foreground/80">学习建议</h3>
                <div className="space-y-2">
                  {report.suggestions.map((s, i) => (
                    <div key={i} className="rounded-xl border border-amber-200 dark:border-amber-800 bg-amber-50/50 dark:bg-amber-950/10 px-4 py-3 text-xs text-foreground/75 leading-relaxed">
                      {s}
                    </div>
                  ))}
                </div>
              </div>
            )}

            {/* 操作按钮 */}
            <div className="flex gap-3 justify-center pt-4">
              <Button variant="outline" className="rounded-xl h-10" onClick={onClose}>
                退出
              </Button>
              <Button className="rounded-xl h-10 gap-2" onClick={handleRetry}>
                <RotateCw className="h-4 w-4" />
                再考一次
              </Button>
            </div>
          </div>
        </div>
        {confirmDialog}
      </div>
    );
  }

  // fallback — 不应到达
  return null;
}

// ─── 折叠错题卡片 ─────────────────────────────────────────

function WeakQuizCard({ item, defaultOpen }: { item: { quizId: number; question: string; correctAnswer: string; yourAnswer: string; explanation?: string }; defaultOpen: boolean }) {
  const [open, setOpen] = useState(defaultOpen);
  return (
    <div className="rounded-xl border border-border/50 bg-card/60 overflow-hidden">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className="w-full flex items-center justify-between px-4 py-3 text-left hover:bg-muted/20 transition-colors"
      >
        <span className="text-xs text-foreground/80 pr-2 line-clamp-1"><MathText text={item.question} /></span>
        {open ? <ChevronUp className="h-3.5 w-3.5 shrink-0 text-muted-foreground" /> : <ChevronDown className="h-3.5 w-3.5 shrink-0 text-muted-foreground" />}
      </button>
      {open && (
        <div className="px-4 pb-4 space-y-2">
          <div className="flex items-start gap-2 text-xs">
            <span className="text-muted-foreground shrink-0">你的答案:</span>
            <span className="text-destructive font-medium">{item.yourAnswer || "(未作答)"}</span>
          </div>
          <div className="flex items-start gap-2 text-xs">
            <span className="text-muted-foreground shrink-0">正确答案:</span>
            <span className="text-lime-600 dark:text-lime-400 font-medium"><MathText text={item.correctAnswer} /></span>
          </div>
          {item.explanation && (
            <div className="flex items-start gap-2 text-xs">
              <span className="text-muted-foreground shrink-0">解析:</span>
              <span className="text-foreground/65"><MathText text={item.explanation} /></span>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
