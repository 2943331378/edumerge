"use client";

import { useState, useEffect, useRef, useCallback } from "react";
import { cn } from "@/lib/utils";
import {
  ChevronRight, ChevronLeft, X, Sparkles,
  Upload, NotebookText, GitFork, Layers, HelpCircle, BookOpen,
  ArrowRight,
} from "lucide-react";

const TOUR_KEY_PREFIX = "edumerge_onboarding_done";

function tourKey(userId?: number | null): string {
  return userId ? `${TOUR_KEY_PREFIX}_${userId}` : TOUR_KEY_PREFIX;
}

/* ══════════════════════════════════════════════════════
   各步骤的顶部插图
   ══════════════════════════════════════════════════════ */

const flowSteps = [
  { icon: Upload, label: "文档大纲", c: "text-primary", bg: "bg-primary/10" },
  { icon: NotebookText, label: "生成笔记", c: "text-primary", bg: "bg-primary/10" },
  { icon: GitFork, label: "思维导图", c: "text-primary", bg: "bg-primary/10" },
  { icon: Layers, label: "闪卡记忆", c: "text-amber-600 dark:text-amber-400", bg: "bg-amber-500/10" },
  { icon: HelpCircle, label: "测验巩固", c: "text-amber-600 dark:text-amber-400", bg: "bg-amber-500/10" },
  { icon: BookOpen, label: "学习日志", c: "text-teal-600 dark:text-teal-400", bg: "bg-teal-500/10" },
];

/** 6 步流程图 — 欢迎页的核心视觉 */
function FlowDiagram() {
  return (
    <div className="flex flex-wrap items-center justify-center gap-1 md:flex-nowrap md:gap-2">
      {flowSteps.map((s, i) => (
        <div key={s.label} className="flex items-center">
          <div
            className="flex flex-col items-center gap-1 group"
            style={{ animationDelay: `${i * 120}ms` }}
          >
            <div className={cn(
              "flex items-center justify-center transition-all duration-300",
              "group-hover:scale-[1.03]",
            )}>
              <s.icon className={cn("h-7 w-7 md:h-9 md:w-9", s.c)} />
            </div>
            <span className="whitespace-nowrap text-[11px] md:text-xs font-medium text-muted-foreground/60">
              {s.label}
            </span>
          </div>
          {i < 5 && (
            <div className="hidden md:block w-8 h-px bg-gradient-to-r from-border/60 to-border/30 mb-5" />
          )}
        </div>
      ))}
    </div>
  );
}

/** 上传插图 — 文档 + 箭头 */
function UploadIllustration() {
  return (
    <div className="relative flex items-center justify-center gap-6 md:gap-10">
      {/* 源文档 */}
      <div className="flex flex-col items-center gap-2">
        <div className="relative flex h-16 w-16 md:h-20 md:w-20 items-center justify-center rounded-2xl bg-muted/40 border border-border/50 shadow-sm">
          <Upload className="h-8 w-8 md:h-10 md:w-10 text-muted-foreground/50" />
          <div className="absolute -top-px -right-px w-0 h-0 border-t-[16px] md:border-t-[20px] border-t-card dark:border-t-[#2D2422] border-l-[16px] md:border-l-[20px] border-l-muted-foreground/15 rounded-tr-2xl" />
        </div>
        <span className="text-[11px] text-muted-foreground/50">PDF · DOCX · PPTX</span>
      </div>

      {/* 加工箭头 */}
      <div className="flex items-center gap-1">
        <span className="text-xs text-primary/25">◆</span>
        <div className="flex items-center">
          <div className="h-[3px] w-10 md:w-16 rounded-full bg-gradient-to-r from-primary/30 to-primary/60" />
          <div className="w-1.5 h-1.5 rounded-full bg-primary/50 shadow-[0_0_6px] shadow-primary/30 ml-0.5" />
        </div>
        <span className="text-xs text-primary/25">◆</span>
      </div>

      {/* 产出物 */}
      <div className="grid grid-cols-3 gap-1.5">
        {[
          { icon: NotebookText, c: "text-amber-600 dark:text-amber-400", bg: "bg-amber-500/10" },
          { icon: GitFork, c: "text-rose-600 dark:text-rose-400", bg: "bg-rose-500/10" },
          { icon: Layers, c: "text-teal-600 dark:text-teal-400", bg: "bg-teal-500/10" },
          { icon: HelpCircle, c: "text-violet-600 dark:text-violet-400", bg: "bg-violet-500/10" },
          { icon: BookOpen, c: "text-emerald-600 dark:text-emerald-400", bg: "bg-emerald-500/10" },
          { icon: Sparkles, c: "text-sky-600 dark:text-sky-400", bg: "bg-sky-500/10" },
        ].map((a, i) => (
          <div key={i} className={cn("flex h-8 w-8 md:h-9 md:w-9 items-center justify-center rounded-lg", a.bg)}>
            <a.icon className={cn("h-4 w-4", a.c)} />
          </div>
        ))}
      </div>
    </div>
  );
}

/** 学习路径插图 — 步骤标签 */
function PathIllustration() {
  return (
    <div className="flex flex-wrap items-center justify-center gap-0 md:flex-nowrap">
      {flowSteps.map((s, i) => (
        <div key={s.label} className="flex items-center">
          <div className={cn(
            "flex flex-col items-center gap-1 px-1.5 md:px-2 py-1.5 rounded-xl",
            i === 0 && "bg-primary/5 ring-1 ring-primary/10",
          )}>
            <div className={cn(
              "flex h-9 w-9 md:h-11 md:w-11 items-center justify-center rounded-xl",
              i === 0 ? "bg-primary/10" : s.bg, "ring-1 ring-current/10",
            )}>
              <s.icon className={cn("h-4.5 w-4.5 md:h-5.5 md:w-5.5", s.c)} />
            </div>
            <span className="whitespace-nowrap text-[11px] md:text-xs font-medium text-muted-foreground/70">
              {s.label}
            </span>
          </div>
          {i < 5 && (
            <div className="hidden md:block w-8 h-px bg-border/40 mb-5" />
          )}
        </div>
      ))}
    </div>
  );
}

/** 对话插图 — 聊天气泡 */
function ChatIllustration() {
  return (
    <div className="flex flex-col gap-3 w-full max-w-xs mx-auto">
      {/* User bubble */}
      <div className="flex justify-end">
        <div className="rounded-2xl rounded-br-md bg-primary/15 px-4 py-2.5 max-w-[80%]">
          <p className="text-sm text-foreground/80">什么是贝叶斯定理？</p>
        </div>
      </div>
      {/* AI reply */}
      <div className="flex justify-start">
        <div className="rounded-2xl rounded-bl-md bg-muted/60 px-4 py-2.5 max-w-[85%]">
          <p className="text-sm text-muted-foreground">
            根据你的教材第 3 章，贝叶斯定理描述了在已知相关事件的条件下...
          </p>
        </div>
      </div>
      {/* Source chip */}
      <div className="flex justify-start">
        <span className="text-[11px] text-muted-foreground/50 bg-muted/30 rounded-full px-2.5 py-0.5">
          📎 来源: 统计学入门.pdf, p.47
        </span>
      </div>
    </div>
  );
}

/** 完成插图 — 品牌标记 + 完成状态 */
function ReadyIllustration() {
  return (
    <div className="flex flex-col items-center gap-3">
      <div className="flex items-center gap-1">
        <span className="text-xl font-brand font-bold tracking-[0.18em] text-primary">EDU</span>
        <span className="text-[12px] text-primary/40">◆</span>
        <span className="text-xl font-brand font-extralight tracking-[0.28em] text-muted-foreground/60">MERGE</span>
      </div>
      {/* 6 个勾 */}
      <div className="flex items-center gap-0">
        {flowSteps.map((s, i) => (
          <div key={s.label} className="flex items-center">
            <div className="flex h-8 w-8 md:h-9 md:w-9 items-center justify-center rounded-xl bg-emerald-500/10">
              <s.icon className="h-4 w-4 text-emerald-600/70 dark:text-emerald-400/70" />
            </div>
            {i < 5 && (
              <div className="w-4 md:w-6 h-px bg-emerald-500/30" />
            )}
          </div>
        ))}
      </div>
    </div>
  );
}

/* ══════════════════════════════════════════════════════
   步骤定义
   ══════════════════════════════════════════════════════ */

interface TourStep {
  title: string;
  desc: string;
  illustration: React.ReactNode;
}

const TOUR_STEPS: TourStep[] = [
  {
    title: "上传一份材料，\nAI 帮你三步吃透",
    desc: "把你的 PDF、Word、PPTX 自动拆解为大纲、笔记、导图、闪卡、测验和学习日志。从被动阅读到主动学习的完整闭环。",
    illustration: <FlowDiagram />,
  },
  {
    title: "在侧边栏上传，\nAI 自动解析",
    desc: "支持 PDF、Word、PPTX、TXT、图片、Markdown、HTML 等格式。上传后 AI 自动提取文本、分类学科、建立向量索引。",
    illustration: <UploadIllustration />,
  },
  {
    title: "三步学习法，\n读懂 · 记住 · 沉淀",
    desc: "先读懂（大纲→笔记→导图），再记住（闪卡→测验），最后沉淀为自己的知识（学习日志）。每步都可随时点击跳转。",
    illustration: <PathIllustration />,
  },
  {
    title: "基于文档的\nAI 智能问答",
    desc: "点击右上角消息按钮或右下角「Ask AI」开始对话。每个回答都能追溯到原文出处，零幻觉 RAG 检索增强。",
    illustration: <ChatIllustration />,
  },
  {
    title: "准备好，\n开始学习吧",
    desc: "上传你的第一份材料，让 AI 帮你从多个维度理解和掌握知识。你的个人知识成长档案将从这里开始。",
    illustration: <ReadyIllustration />,
  },
];

/* ══════════════════════════════════════════════════════
   组件
   ══════════════════════════════════════════════════════ */

interface Props {
  open: boolean;
  onClose: () => void;
  userId?: number | null;
}

export function OnboardingTour({ open, onClose, userId }: Props) {
  const [step, setStep] = useState(0);
  const [exiting, setExiting] = useState(false);
  const [animKey, setAnimKey] = useState(0); // key for crossfade
  const cardRef = useRef<HTMLDivElement>(null);
  const closeBtnRef = useRef<HTMLButtonElement>(null);
  const current = TOUR_STEPS[step];
  const isLast = step === TOUR_STEPS.length - 1;
  const isFirst = step === 0;

  const finish = useCallback(() => {
    localStorage.setItem(tourKey(userId), "1");
    setExiting(true);
    setTimeout(onClose, 300);
  }, [userId, onClose]);

  const goNext = useCallback(() => {
    if (isLast) { finish(); return; }
    setAnimKey((k) => k + 1);
    setStep((v) => v + 1);
  }, [isLast, finish]);

  const goPrev = useCallback(() => {
    if (isFirst) return;
    setAnimKey((k) => k + 1);
    setStep((v) => v - 1);
  }, [isFirst]);

  // Focus trap + auto-focus close button
  useEffect(() => {
    if (!open) return;
    const focusTimer = setTimeout(() => closeBtnRef.current?.focus(), 100);

    const handleTab = (e: KeyboardEvent) => {
      if (e.key !== "Tab" || !cardRef.current) return;
      const focusable = cardRef.current.querySelectorAll<HTMLElement>(
        'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
      );
      if (focusable.length === 0) return;
      const first = focusable[0];
      const last = focusable[focusable.length - 1];
      if (e.shiftKey && document.activeElement === first) {
        e.preventDefault(); last.focus();
      } else if (!e.shiftKey && document.activeElement === last) {
        e.preventDefault(); first.focus();
      }
    };
    window.addEventListener("keydown", handleTab);
    return () => {
      clearTimeout(focusTimer);
      window.removeEventListener("keydown", handleTab);
    };
  }, [open, step]);

  // Keyboard nav
  useEffect(() => {
    if (!open) return;
    const handleKey = (e: KeyboardEvent) => {
      // Enter 修复双触发：焦点在按钮上时原生 click 已执行动作，全局监听不得再跑一次
      // （方向键不会原生激活按钮，保持任意焦点下可用）
      const t = e.target as HTMLElement | null;
      const onInteractive = !!t?.closest("button, input, textarea, select, a");
      if (e.key === "ArrowRight" || (e.key === "Enter" && !onInteractive)) goNext();
      if (e.key === "ArrowLeft") goPrev();
      if (e.key === "Escape") finish();
    };
    window.addEventListener("keydown", handleKey);
    return () => window.removeEventListener("keydown", handleKey);
  }, [open, step, isFirst, isLast, goNext, goPrev, finish]);

  if (!open) return null;

  return (
    <div
      className={cn(
        "fixed inset-0 z-[100] flex items-center justify-center p-4 sm:p-6",
        exiting ? "animate-out fade-out duration-200" : "animate-in fade-in duration-300",
      )}
    >
      {/* Background — 暖色半透明遮罩；点击=前进（误触不应永久终结引导） */}
      <div
        className="absolute inset-0 bg-background/80 backdrop-blur-xl"
        onClick={goNext}
      />

      {/* Card */}
      <div
        ref={cardRef}
        role="dialog"
        aria-modal="true"
        aria-label={`使用引导 — 步骤 ${step + 1} / ${TOUR_STEPS.length}`}
        className={cn(
          "relative w-full max-w-xl rounded-2xl overflow-hidden",
          "bg-card border border-border/50",
          "shadow-lg shadow-black/[0.08] dark:shadow-black/40",
          exiting
            ? "animate-out zoom-out-95 fade-out duration-200"
            : "animate-in zoom-in-95 fade-in duration-300",
        )}
      >
        {/* ═══ 顶部渐变品牌条 ═══ */}
        <div className="h-1.5 bg-gradient-to-r from-primary via-primary/80 to-primary/30" />

        {/* ═══ 插图区域 — 每步的核心视觉锚点 ═══ */}
        <div className="relative overflow-hidden">
          <div
            className="px-4 sm:px-8 py-8 sm:py-10 flex items-center justify-center bg-gradient-to-b from-primary/[0.03] via-primary/[0.02] to-transparent"
            key={animKey}
          >
            <div className="animate-in fade-in slide-in-from-bottom-2 duration-300">
              {current.illustration}
            </div>
          </div>
        </div>

        {/* ═══ 内容区 ═══ */}
        <div className="px-5 sm:px-8 pt-2 pb-2">
          <h2
            className="font-brand-heading text-2xl sm:text-[26px] font-bold leading-snug whitespace-pre-line"
            key={`title-${animKey}`}
          >
            <span className="animate-in fade-in slide-in-from-bottom-1 duration-200">
              {current.title}
            </span>
          </h2>
          <p
            className="mt-3 text-sm sm:text-[15px] text-muted-foreground leading-relaxed"
            key={`desc-${animKey}`}
          >
            <span className="animate-in fade-in duration-300">
              {current.desc}
            </span>
          </p>
        </div>

        {/* ═══ 底部导航 ═══ */}
        <div className="flex items-center justify-between px-5 sm:px-8 pb-5 pt-5">
          {/* 上一步 */}
          <button
            type="button"
            onClick={goPrev}
            disabled={isFirst}
            className={cn(
              "flex items-center gap-1 rounded-lg px-3 py-2 text-sm font-medium transition-all min-h-[40px]",
              isFirst
                ? "text-muted-foreground/20 cursor-not-allowed"
                : "text-muted-foreground hover:text-foreground hover:bg-muted",
            )}
          >
            <ChevronLeft className="h-4 w-4" />
            上一步
          </button>

          {/* ◆ 步骤指示器 — 移动端隐藏（箭头+跳过已足够，44px 圆点会挤爆底栏） */}
          <div className="hidden sm:flex items-center gap-2" key={`dots-${animKey}`}>
            {TOUR_STEPS.map((_, i) => (
              <button
                key={i}
                type="button"
                onClick={() => { if (i !== step) { setAnimKey((k) => k + 1); setStep(i); } }}
                className={cn(
                  "flex min-w-[44px] min-h-[44px] items-center justify-center rounded-lg transition-all duration-300",
                  i === step
                    ? "text-primary scale-125"
                    : i < step
                      ? "text-primary/30 hover:text-primary/50"
                      : "text-muted-foreground/15 hover:text-muted-foreground/30",
                )}
                aria-label={`步骤 ${i + 1}`}
              >
                <span className="text-[11px]">◆</span>
              </button>
            ))}
          </div>

          {/* 下一步 / 开始 */}
          <div className="flex items-center gap-2">
            {!isLast && (
              <button
                type="button"
                onClick={finish}
                className="text-sm text-muted-foreground/40 hover:text-muted-foreground transition-colors px-2 hidden sm:block"
              >
                跳过
              </button>
            )}
            <button
              type="button"
              onClick={goNext}
              className={cn(
                "flex items-center gap-1.5 rounded-lg px-4 py-2 text-sm font-medium transition-all min-h-[40px]",
                isLast
                  ? "bg-primary text-primary-foreground shadow-md shadow-primary/20 hover:shadow-lg hover:bg-primary/95"
                  : "bg-primary/10 text-primary hover:bg-primary/15",
              )}
            >
              {isLast ? (
                <>开始使用 <ArrowRight className="h-4 w-4" /></>
              ) : (
                <>下一步 <ChevronRight className="h-4 w-4" /></>
              )}
            </button>
          </div>
        </div>

        {/* X 关闭按钮 — 右上角 */}
        <button
          ref={closeBtnRef}
          type="button"
          onClick={finish}
          aria-label="关闭引导"
          className="absolute top-3 right-3 flex h-8 w-8 items-center justify-center rounded-lg bg-background/60 backdrop-blur-sm text-muted-foreground/60 hover:text-foreground hover:bg-muted transition-all"
        >
          <X className="h-4 w-4" />
        </button>

        {/* 移动端跳过（底部空间不够时显示） */}
        {!isLast && (
          <div className="sm:hidden flex justify-center pb-4 -mt-1">
            <button
              type="button"
              onClick={finish}
              className="text-xs text-muted-foreground/40 hover:text-muted-foreground transition-colors"
            >
              跳过引导
            </button>
          </div>
        )}
      </div>
    </div>
  );
}

/* ══════════════════════════════════════════════════════
   Exports
   ══════════════════════════════════════════════════════ */

export function isOnboardingDone(userId?: number | null): boolean {
  if (typeof window === "undefined") return true;
  return localStorage.getItem(tourKey(userId)) === "1";
}

export function resetOnboarding(userId?: number | null): void {
  localStorage.removeItem(tourKey(userId));
}
