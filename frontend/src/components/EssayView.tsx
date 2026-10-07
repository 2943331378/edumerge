"use client";

/**
 * 主观题批改组件 — 简答/论述题通用批改
 *
 * 功能:
 * - 列表模式: 历史批改记录(题目+分数), 顶部「新建练习」入口
 * - 练习模式: 自拟/AI生成的题目 + 作答 + 批改报告
 * - 批改报告: 评分 + 采分点核对 + 逐段批注 + 亮点/不足/建议 + 参考要点
 * - 支持从历史记录查看只读报告, 可重新批改
 */

import { useState, useEffect, useRef, useCallback } from "react";
import { Button } from "@/components/ui/button";
import { StateBlock } from "@/components/ui/state-block";
import { Card, CardContent } from "@/components/ui/card";
import { GenerationProgress } from "@/components/GenerationProgress";
import type { GenerationPhase } from "@/components/GenerationProgress";
import { cn } from "@/lib/utils";
import { toast } from "sonner";
import type { EssayRecord, EssayFeedback } from "@/lib/api";
import { generateEssayQuestion, gradeEssay, listEssays, deleteEssay } from "@/lib/api";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import {
  BookOpen,
  PenLine,
  Sparkles,
  Check,
  X,
  Minus,
  AlertTriangle,
  Lightbulb,
  ChevronDown,
  ArrowLeft,
  Loader2,
  Trash2,
  Clock,
  Plus,
} from "lucide-react";

// ─── 批改阶段定义 ────────────────────────────────────────────────

const ESSAY_GRADING_PHASES: GenerationPhase[] = [
  { key: "extract", label: "提取文档要点", detail: "定位与题目相关的核心内容" },
  { key: "pointcheck", label: "核对采分点", detail: "逐一比对作答的覆盖情况" },
  { key: "annotate", label: "逐段批注", detail: "对作答段落进行针对性评语" },
  { key: "reference", label: "生成参考要点", detail: "整理完整答题要点" },
];

// ─── 工具函数 ──────────────────────────────────────────────────

/** 安全解析后端可能序列化为字符串的 feedback_json */
function parseEssayFeedback(
  feedback: EssayFeedback | string | null | undefined,
): EssayFeedback | null {
  if (!feedback) return null;
  if (typeof feedback === "string") {
    try {
      return JSON.parse(feedback) as EssayFeedback;
    } catch {
      return null;
    }
  }
  return feedback;
}

/** 截断文本到指定字数 */
function truncateText(text: string, maxLen: number): string {
  if (!text) return "";
  return text.length > maxLen ? text.slice(0, maxLen) + "…" : text;
}

/** 格式化日期 */
function formatDate(dateStr: string): string {
  try {
    const d = new Date(dateStr);
    return d.toLocaleDateString("zh-CN", {
      month: "short",
      day: "numeric",
      hour: "2-digit",
      minute: "2-digit",
    });
  } catch {
    return dateStr;
  }
}

/** 评分色阶 (徽章用) */
function scoreBadgeColor(score: number): string {
  if (score >= 80) return "text-teal-600 dark:text-teal-400 bg-teal-50 dark:bg-teal-950/30 border-teal-200 dark:border-teal-800";
  if (score >= 60) return "text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-950/30 border-amber-200 dark:border-amber-800";
  return "text-destructive bg-destructive/5 border-destructive/20";
}

/** 评分大数字色阶 */
function scoreTextColor(score: number): string {
  if (score >= 85) return "text-teal-600 dark:text-teal-400";
  if (score >= 70) return "text-lime-600 dark:text-lime-400";
  if (score >= 60) return "text-amber-600 dark:text-amber-400";
  return "text-destructive";
}

/** 评级文案 */
function scoreLabel(score: number): string {
  if (score >= 85) return "优秀";
  if (score >= 70) return "良好";
  if (score >= 60) return "及格";
  return "需加强";
}

// ─── 组件 Props ─────────────────────────────────────────────────

interface Props {
  docId: number | null;
  docUuid: string | null;
  sessionId: number | null;
  onBack: () => void;
  onContextChange?: (hint: string) => void;
}

export function EssayView({
  docId,
  docUuid,
  sessionId,
  onBack,
  onContextChange,
}: Props) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  // ─── 视图状态 ─────────────────────────────────────────────────
  const [mode, setMode] = useState<"list" | "practice">("list");
  const [viewingRecord, setViewingRecord] = useState<EssayRecord | null>(null);

  // 列表
  const [essays, setEssays] = useState<EssayRecord[]>([]);
  const [listLoading, setListLoading] = useState(true);
  const [listError, setListError] = useState(false);

  // 练习
  const [question, setQuestion] = useState("");
  const [answer, setAnswer] = useState("");
  const [generatingQuestion, setGeneratingQuestion] = useState(false);
  const [grading, setGrading] = useState(false);
  const [gradingStatus, setGradingStatus] = useState<"running" | "error">("running");
  const [gradingError, setGradingError] = useState("");
  const [gradeResult, setGradeResult] = useState<EssayRecord | null>(null);
  const [refAnswerExpanded, setRefAnswerExpanded] = useState(false);

  // AbortController + React 18 double-mount 安全
  const abortRef = useRef<AbortController | null>(null);
  const mountedRef = useRef(true);
  const prevCounterRef = useRef<number | undefined>(undefined);

  // mount/cleanup — 三元防护: cleanup 不 abort
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      prevCounterRef.current = undefined;
    };
  }, []);

  // ─── 数据加载 ─────────────────────────────────────────────────

  const loadList = useCallback(async () => {
    if (!docId) return;
    setListLoading(true);
    setListError(false);
    try {
      const data = await listEssays(docId);
      setEssays(data);
    } catch {
      setListError(true); // 加载失败 ≠ 没有记录，必须可见且可重试
    }
    setListLoading(false);
  }, [docId]);

  useEffect(() => {
    loadList();
  }, [loadList]);

  // ─── 上下文上报 ───────────────────────────────────────────────

  useEffect(() => {
    if (mode === "practice") {
      onContextChange?.("用户在进行主观题练习(生成题目/作答批改)");
    } else {
      onContextChange?.(`用户在主观题练习列表 (${essays.length} 条记录)`);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mode, essays.length, onContextChange]);

  // ─── 操作处理 ─────────────────────────────────────────────────

  /** AI 生成题目 */
  const handleGenerateQuestion = async () => {
    if (!docId || generatingQuestion) return;
    setGeneratingQuestion(true);
    try {
      const result = await generateEssayQuestion({
        docId,
        docUuid,
        sessionId,
      });
      setQuestion(result.question);
      toast.success("题目已生成");
    } catch (err) {
      // 主动取消静默；超时/真实错误给出可读提示
      if ((err as Error).name !== "AbortError") {
        toast.error((err as Error).message || "题目生成失败");
      }
    }
    setGeneratingQuestion(false);
  };

  /** 提交批改 */
  const handleGrade = async () => {
    if (!docId || grading) return;
    const controller = new AbortController();
    abortRef.current = controller;
    setGrading(true);
    setGradingStatus("running");
    setGradingError("");

    try {
      const result = await gradeEssay(
        {
          docId,
          docUuid,
          sessionId,
          question: question.trim(),
          answer: answer.trim(),
        },
        controller.signal,
      );
      if (!mountedRef.current || abortRef.current !== controller) return;
      setGradeResult(result);
      setGradingStatus("running"); // 成功时由报告接管，不展示 success 态
    } catch (err) {
      if (!mountedRef.current || abortRef.current !== controller) return;
      if ((err as Error).name !== "AbortError") {
        setGradingStatus("error");
        const msg = (err as Error).message || "批改失败，请重试";
        setGradingError(msg);
        toast.error(msg);
      }
    } finally {
      if (abortRef.current === controller) {
        abortRef.current = null;
        setGrading(false);
      }
    }
  };

  /** 取消批改 */
  const cancelGrading = () => {
    if (abortRef.current) {
      abortRef.current.abort();
      abortRef.current = null;
    }
    setGrading(false);
    toast.info("已取消批改");
  };

  /** 删除记录 */
  const handleDelete = async (id: number) => {
    if (
      !(await confirm({
        title: "删除批改记录",
        description: "确定删除该条批改记录？删除后无法恢复。",
        confirmLabel: "删除",
        destructive: true,
      }))
    )
      return;
    try {
      await deleteEssay(id);
      setEssays((prev) => prev.filter((e) => e.id !== id));
      toast.success("已删除");
    } catch {
      toast.error("删除失败");
    }
  };

  /** 查看历史记录 — 进入练习模式只读 */
  const handleViewRecord = (record: EssayRecord) => {
    setViewingRecord(record);
    setQuestion(record.question);
    setAnswer(record.answer);
    setGradeResult(record);
    setGrading(false);
    setGradingError("");
    setRefAnswerExpanded(false);
    setMode("practice");
  };

  /** 重新批改 (从历史记录) */
  const handleRegrade = () => {
    setViewingRecord(null);
    setGradeResult(null);
    handleGrade();
  };

  /** 再练一题 — 清空并回到练习初始 */
  const handleNewPractice = () => {
    setQuestion("");
    setAnswer("");
    setGradeResult(null);
    setViewingRecord(null);
    setGrading(false);
    setGradingError("");
    setRefAnswerExpanded(false);
  };

  /** 返回列表 */
  const handleBackToList = () => {
    setMode("list");
    setViewingRecord(null);
    loadList();
  };

  /** 从列表进入新建练习 */
  const handleStartPractice = () => {
    setQuestion("");
    setAnswer("");
    setGradeResult(null);
    setViewingRecord(null);
    setGrading(false);
    setGradingError("");
    setRefAnswerExpanded(false);
    setMode("practice");
  };

  // ─── 派生物 ────────────────────────────────────────────────────

  const feedback = parseEssayFeedback(gradeResult?.feedback);
  const isReadOnly = viewingRecord !== null && gradeResult?.id === viewingRecord.id;
  const canSubmit =
    question.trim().length >= 5 && answer.trim().length >= 20 && !grading;
  const answerCharCount = answer.length;

  // ─── 渲染: 批改中 ──────────────────────────────────────────────

  if (mode === "practice" && grading) {
    return (
      <div className="flex-1 flex flex-col items-center justify-center">
        <GenerationProgress
          phases={ESSAY_GRADING_PHASES}
          title="正在批改作答"
          status={gradingStatus}
          onCancel={cancelGrading}
          errorMessage={gradingError}
        />
        {gradingStatus === "error" && (
          <div className="flex gap-2 mt-2">
            <Button
              variant="outline"
              size="sm"
              className="rounded-xl h-8"
              onClick={handleBackToList}
            >
              <ArrowLeft className="h-3.5 w-3.5 mr-1" />
              返回列表
            </Button>
            <Button
              size="sm"
              className="rounded-xl h-8"
              onClick={handleGrade}
            >
              重试
            </Button>
          </div>
        )}
      </div>
    );
  }

  // ─── 渲染: 报告 ────────────────────────────────────────────────

  if (mode === "practice" && gradeResult && !grading) {
    return (
      <div className="flex flex-col h-full">
        {/* 顶部导航栏 */}
        <div className="flex items-center gap-2 px-4 py-2 border-b bg-muted/20 shrink-0">
          <Button
            variant="ghost"
            size="sm"
            className="h-7 rounded-lg text-xs gap-1.5"
            onClick={handleBackToList}
          >
            <ArrowLeft className="h-3 w-3" />
            返回列表
          </Button>
          <span className="text-[11px] text-muted-foreground/40">/</span>
          <span className="text-[11px] text-muted-foreground">
            {isReadOnly ? "批改报告" : "批改完成"}
          </span>
        </div>

        {/* 报告内容 */}
        <div className="flex-1 overflow-y-auto">
          <div className="max-w-3xl mx-auto px-4 sm:px-6 py-6 space-y-6">
            {/* 题目卡 (只读) */}
            <Card className="rounded-2xl border-border/60 shadow-sm bg-muted/10">
              <CardContent className="p-4 sm:p-5">
                <span className="text-[11px] font-medium text-muted-foreground/50 uppercase tracking-wider">
                  题目
                </span>
                <p className="mt-1 text-sm font-brand-heading leading-relaxed text-foreground/85">
                  {gradeResult.question}
                </p>
              </CardContent>
            </Card>

            {/* 作答卡 (只读) */}
            <Card className="rounded-2xl border-border/60 shadow-sm bg-muted/10">
              <CardContent className="p-4 sm:p-5">
                <span className="text-[11px] font-medium text-muted-foreground/50 uppercase tracking-wider">
                  你的作答
                </span>
                <div className="mt-1 text-sm leading-relaxed text-foreground/80 whitespace-pre-wrap">
                  {gradeResult.answer}
                </div>
              </CardContent>
            </Card>

            {/* ── 评分 ── */}
            {feedback && (
              <>
                <div className="flex flex-col items-center py-4 gap-1">
                  <div className="flex items-baseline gap-1">
                    <span
                      className={cn(
                        "text-[56px] font-bold tabular-nums leading-none",
                        scoreTextColor(feedback.score),
                      )}
                    >
                      {feedback.score}
                    </span>
                    <span className="text-base text-muted-foreground">分</span>
                  </div>
                  <span
                    className={cn(
                      "text-sm font-medium",
                      scoreTextColor(feedback.score),
                    )}
                  >
                    {scoreLabel(feedback.score)}
                  </span>
                </div>

                {/* ── 采分点核对 ── */}
                {feedback.pointCheck && feedback.pointCheck.length > 0 && (
                  <section className="space-y-3">
                    <h3 className="text-sm font-semibold text-foreground/80">
                      采分点核对
                    </h3>
                    <div className="space-y-2">
                      {feedback.pointCheck.map((pc, i) => (
                        <div
                          key={i}
                          className={cn(
                            "flex items-start gap-3 rounded-xl border px-4 py-3 text-sm",
                            pc.status === "FULL" &&
                              "border-teal-200 dark:border-teal-800 bg-teal-50/50 dark:bg-teal-950/10",
                            pc.status === "PARTIAL" &&
                              "border-amber-200 dark:border-amber-800 bg-amber-50/50 dark:bg-amber-950/10",
                            pc.status === "MISSED" &&
                              "border-destructive/20 bg-destructive/5",
                          )}
                        >
                          <span className="shrink-0 mt-0.5">
                            {pc.status === "FULL" && (
                              <Check className="h-4 w-4 text-teal-600 dark:text-teal-400" />
                            )}
                            {pc.status === "PARTIAL" && (
                              <Minus className="h-4 w-4 text-amber-600 dark:text-amber-400" />
                            )}
                            {pc.status === "MISSED" && (
                              <X className="h-4 w-4 text-destructive" />
                            )}
                          </span>
                          <div className="min-w-0">
                            <p className="text-foreground/85">{pc.point}</p>
                            {pc.note && (
                              <p className="mt-0.5 text-xs text-muted-foreground">
                                {pc.note}
                              </p>
                            )}
                          </div>
                        </div>
                      ))}
                    </div>
                  </section>
                )}

                {/* ── 逐段批注 ── */}
                {feedback.paragraphComments &&
                  feedback.paragraphComments.length > 0 && (
                    <section className="space-y-3">
                      <h3 className="text-sm font-semibold text-foreground/80">
                        逐段批注
                      </h3>
                      <div className="space-y-3">
                        {feedback.paragraphComments.map((pc, i) => (
                          <div
                            key={i}
                            className="rounded-xl border border-border/40 overflow-hidden"
                          >
                            <div className="border-l-2 border-primary/40 bg-muted/10 px-4 py-2.5">
                              <p className="text-xs text-muted-foreground italic leading-relaxed">
                                &ldquo;{pc.quote}&rdquo;
                              </p>
                            </div>
                            <div className="px-4 py-2.5">
                              <p className="text-sm text-foreground/80">
                                {pc.comment}
                              </p>
                            </div>
                          </div>
                        ))}
                      </div>
                    </section>
                  )}

                {/* ── 亮点 / 不足 / 建议 三列 ── */}
                <section className="grid grid-cols-1 md:grid-cols-3 gap-4">
                  {/* 亮点 */}
                  {feedback.strengths && feedback.strengths.length > 0 && (
                    <div className="space-y-2">
                      <h4 className="text-xs font-semibold text-teal-600 dark:text-teal-400 flex items-center gap-1.5">
                        <Sparkles className="h-3.5 w-3.5" />
                        亮点
                      </h4>
                      <ul className="space-y-1.5">
                        {feedback.strengths.map((s, i) => (
                          <li
                            key={i}
                            className="text-xs text-foreground/75 leading-relaxed pl-3 border-l-2 border-teal-200 dark:border-teal-800"
                          >
                            {s}
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}

                  {/* 不足 */}
                  {feedback.weaknesses && feedback.weaknesses.length > 0 && (
                    <div className="space-y-2">
                      <h4 className="text-xs font-semibold text-destructive flex items-center gap-1.5">
                        <AlertTriangle className="h-3.5 w-3.5" />
                        不足
                      </h4>
                      <ul className="space-y-1.5">
                        {feedback.weaknesses.map((w, i) => (
                          <li
                            key={i}
                            className="text-xs text-foreground/75 leading-relaxed pl-3 border-l-2 border-destructive/20"
                          >
                            {w}
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}

                  {/* 建议 */}
                  {feedback.suggestions && feedback.suggestions.length > 0 && (
                    <div className="space-y-2">
                      <h4 className="text-xs font-semibold text-amber-600 dark:text-amber-400 flex items-center gap-1.5">
                        <Lightbulb className="h-3.5 w-3.5" />
                        建议
                      </h4>
                      <ul className="space-y-1.5">
                        {feedback.suggestions.map((s, i) => (
                          <li
                            key={i}
                            className="text-xs text-foreground/75 leading-relaxed pl-3 border-l-2 border-amber-200 dark:border-amber-800"
                          >
                            {s}
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </section>

                {/* ── 参考要点 (可折叠) ── */}
                {feedback.referenceAnswer && (
                  <section className="space-y-2">
                    <button
                      type="button"
                      className="flex items-center gap-1.5 text-sm font-semibold text-foreground/80 hover:text-foreground transition-colors"
                      onClick={() =>
                        setRefAnswerExpanded((v) => !v)
                      }
                    >
                      <ChevronDown
                        className={cn(
                          "h-4 w-4 transition-transform duration-200",
                          refAnswerExpanded && "rotate-180",
                        )}
                      />
                      参考要点（阅卷采分点风格）
                    </button>
                    {refAnswerExpanded && (
                      <Card className="rounded-2xl border-border/40 bg-muted/10">
                        <CardContent className="p-4">
                          <div className="text-sm leading-relaxed text-foreground/80 whitespace-pre-wrap">
                            {feedback.referenceAnswer}
                          </div>
                        </CardContent>
                      </Card>
                    )}
                  </section>
                )}
              </>
            )}

            {/* ── 底部操作 ── */}
            <div className="flex flex-col sm:flex-row gap-3 pt-4 border-t border-border/40">
              {isReadOnly ? (
                <Button
                  className="rounded-xl h-11 px-6 text-sm"
                  onClick={handleRegrade}
                >
                  重新批改
                </Button>
              ) : (
                <Button
                  variant="outline"
                  className="rounded-xl h-11 px-6 text-sm"
                  onClick={handleNewPractice}
                >
                  <PenLine className="h-4 w-4 mr-1.5" />
                  再练一题
                </Button>
              )}
              <Button
                variant="ghost"
                className="rounded-xl h-11 px-6 text-sm"
                onClick={handleBackToList}
              >
                <ArrowLeft className="h-4 w-4 mr-1.5" />
                返回列表
              </Button>
            </div>
          </div>
        </div>
      </div>
    );
  }

  // ─── 渲染: 练习模式 (作答中) ────────────────────────────────────

  if (mode === "practice") {
    return (
      <div className="flex flex-col h-full">
        {/* 顶部导航栏 */}
        <div className="flex items-center gap-2 px-4 py-2 border-b bg-muted/20 shrink-0">
          <Button
            variant="ghost"
            size="sm"
            className="h-7 rounded-lg text-xs gap-1.5"
            onClick={handleBackToList}
          >
            <ArrowLeft className="h-3 w-3" />
            返回列表
          </Button>
          <span className="text-[11px] text-muted-foreground/40">/</span>
          <span className="text-[11px] text-muted-foreground">新建练习</span>
        </div>

        {/* 练习内容 */}
        <div className="flex-1 overflow-y-auto">
          <div className="max-w-3xl mx-auto px-4 sm:px-6 py-6 space-y-5">
            {/* ① 题目卡 */}
            <Card className="rounded-2xl border-border/60 shadow-sm">
              <CardContent className="p-4 sm:p-5 space-y-3">
                <label className="text-[11px] font-medium text-muted-foreground/50 uppercase tracking-wider">
                  题目
                </label>
                <textarea
                  value={question}
                  onChange={(e) => setQuestion(e.target.value)}
                  placeholder="自拟简答/论述题，如：试述XX的适用条件及其边界。或点击下方按钮由 AI 基于文档生成"
                  rows={3}
                  className="w-full rounded-xl border border-border/60 bg-background px-4 py-2.5 text-sm outline-none transition-all focus:border-primary/50 focus:ring-2 focus:ring-primary/10 resize-none placeholder:text-muted-foreground/40 font-brand-heading"
                />
                <Button
                  variant="outline"
                  size="sm"
                  className="rounded-xl gap-1.5 h-8"
                  onClick={handleGenerateQuestion}
                  disabled={generatingQuestion || !docId}
                >
                  {generatingQuestion ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                  ) : (
                    <Sparkles className="h-3.5 w-3.5" />
                  )}
                  AI 生成题目
                </Button>
              </CardContent>
            </Card>

            {/* ② 作答卡 */}
            <Card className="rounded-2xl border-border/60 shadow-sm">
              <CardContent className="p-4 sm:p-5 space-y-3">
                <label className="text-[11px] font-medium text-muted-foreground/50 uppercase tracking-wider">
                  作答
                </label>
                <textarea
                  value={answer}
                  onChange={(e) => setAnswer(e.target.value)}
                  placeholder="在此作答…"
                  rows={10}
                  className="w-full rounded-xl border border-border/60 bg-background px-4 py-2.5 text-sm outline-none transition-all focus:border-primary/50 focus:ring-2 focus:ring-primary/10 resize-none placeholder:text-muted-foreground/40"
                />
                <div className="flex items-center justify-between">
                  <p className="text-[11px] text-muted-foreground/50">
                    建议先列提纲再作答，批改按采分点核对
                  </p>
                  <span className="text-xs text-muted-foreground tabular-nums">
                    {answerCharCount} 字
                  </span>
                </div>
              </CardContent>
            </Card>

            {/* ③ 提交按钮 */}
            <div className="flex justify-end pt-1">
              <Button
                className="rounded-xl h-11 px-8 text-sm"
                disabled={!canSubmit}
                onClick={handleGrade}
              >
                <Sparkles className="h-4 w-4 mr-1.5" />
                提交批改
              </Button>
            </div>
          </div>
        </div>
      </div>
    );
  }

  // ─── 渲染: 列表模式 ────────────────────────────────────────────

  // 加载中
  if (listLoading) {
    return (
      <div className="flex-1 flex items-center justify-center">
        <Loader2
          className="h-5 w-5 animate-spin text-muted-foreground"
          aria-label="加载中"
        />
        <span className="sr-only">加载中...</span>
      </div>
    );
  }

  // 列表加载失败 — 可见的错误 + 重试（不伪装成空态）
  if (listError) {
    return (
      <StateBlock
        variant="error"
        title="批改记录加载失败"
        description="网络或服务异常，请重试。"
        onRetry={loadList}
      />
    );
  }

  // 空态
  if (essays.length === 0) {
    return (
      <div className="flex-1 flex flex-col items-center justify-center gap-4 text-muted-foreground">
        <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
          <BookOpen className="h-7 w-7 text-muted-foreground/40" />
        </div>
        <div className="text-center space-y-1.5">
          <p className="text-sm font-medium">还没有批改记录</p>
          <p className="text-xs text-muted-foreground/50">
            输入简答或论述题，AI 将基于文档内容进行采分点批改
          </p>
        </div>
        <div className="flex gap-2">
          <Button
            className="rounded-xl h-10 px-5 text-sm gap-1.5"
            onClick={handleStartPractice}
          >
            <Plus className="h-4 w-4" />
            新建练习
          </Button>
          <Button
            variant="outline"
            size="sm"
            className="rounded-xl h-8"
            onClick={onBack}
          >
            <ArrowLeft className="h-3.5 w-3.5 mr-1" />
            返回
          </Button>
        </div>
      </div>
    );
  }

  // 列表
  return (
    <div className="flex flex-col h-full">
      {/* 顶部导航栏 */}
      <div className="flex items-center gap-2 px-4 py-2 border-b bg-muted/20 shrink-0">
        <Button
          variant="ghost"
          size="sm"
          className="h-7 rounded-lg text-xs gap-1.5"
          onClick={onBack}
        >
          <ArrowLeft className="h-3 w-3" />
          返回
        </Button>
        <span className="text-[11px] text-muted-foreground/40">/</span>
        <span className="text-[11px] text-muted-foreground">主观题练习</span>
        <span className="ml-auto text-[11px] text-muted-foreground">
          {essays.length} 条记录
        </span>
        <Button
          size="sm"
          className="rounded-xl gap-1.5 h-8 text-xs"
          onClick={handleStartPractice}
        >
          <Plus className="h-3.5 w-3.5" />
          新建练习
        </Button>
      </div>

      {/* 条目列表 */}
      <div className="flex-1 overflow-y-auto">
        <div className="max-w-2xl mx-auto px-4 sm:px-6 py-6 space-y-3">
          {essays.map((essay) => {
            const fb = parseEssayFeedback(essay.feedback);
            const score = fb?.score ?? essay.score ?? 0;
            return (
              <Card
                key={essay.id}
                className="rounded-2xl border-border/60 shadow-sm hover:shadow-md transition-shadow duration-200 cursor-pointer group"
              >
                <CardContent className="p-4">
                  <div className="flex items-start gap-3">
                    {/* 题目 + 时间 */}
                    <button
                      type="button"
                      className="flex-1 min-w-0 text-left"
                      onClick={() => handleViewRecord(essay)}
                    >
                      <p className="text-sm font-brand-heading leading-relaxed text-foreground/85 line-clamp-2">
                        {essay.question || "(无题目)"}
                      </p>
                      <div className="flex items-center gap-2 mt-1.5">
                        <Clock className="h-3 w-3 text-muted-foreground/30" />
                        <span className="text-[11px] text-muted-foreground/50">
                          {formatDate(essay.createdAt)}
                        </span>
                      </div>
                    </button>

                    {/* 分数徽章 */}
                    <div className="flex items-center gap-2 shrink-0">
                      {score !== 0 || fb ? (
                        <span
                          className={cn(
                            "inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold tabular-nums",
                            scoreBadgeColor(score),
                          )}
                        >
                          {score} 分
                        </span>
                      ) : null}

                      {/* 删除按钮 */}
                      <button
                        type="button"
                        className="shrink-0 p-1 max-md:p-0 max-md:opacity-100 max-md:min-w-[44px] max-md:min-h-[44px] max-md:flex max-md:items-center max-md:justify-center rounded-lg text-muted-foreground/20 hover:text-destructive hover:bg-destructive/5 opacity-0 group-hover:opacity-100 transition-all"
                        onClick={(e) => {
                          e.stopPropagation();
                          handleDelete(essay.id);
                        }}
                        aria-label="删除记录"
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      </div>

      {confirmDialog}
    </div>
  );
}
