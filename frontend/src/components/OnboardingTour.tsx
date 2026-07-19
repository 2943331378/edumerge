"use client";

import { useState, useEffect, useRef } from "react";
import { cn } from "@/lib/utils";
import {
  FileText, ChevronRight, ChevronLeft, X, Sparkles,
  Upload, NotebookText, GitFork, Layers, HelpCircle, BookOpen,
  MessageSquare, ArrowRight,
} from "lucide-react";

const TOUR_KEY_PREFIX = "edumerge_onboarding_done";

/** 按用户隔离的 localStorage key */
function tourKey(userId?: number | null): string {
  return userId ? `${TOUR_KEY_PREFIX}_${userId}` : TOUR_KEY_PREFIX;
}

interface TourStep {
  id: number;
  title: string;
  desc: string;
  /** Icon to display as the step's visual anchor */
  icon: React.ElementType;
  /** Where the card should position */
  position: "center" | "left" | "top";
  /** Mini visual below the description */
  visual?: React.ReactNode;
}

/* ─── 6 步迷你流程图（复用样式） ─── */
const stepItems = [
  { icon: Upload, label: "上传" },
  { icon: NotebookText, label: "笔记" },
  { icon: GitFork, label: "导图" },
  { icon: Layers, label: "闪卡" },
  { icon: HelpCircle, label: "测验" },
  { icon: BookOpen, label: "日志" },
];

function MiniFlow() {
  return (
    <div className="flex items-center justify-center gap-0.5 mt-1">
      {stepItems.map((s, i) => (
        <div key={s.label} className="flex items-center">
          <div className="flex flex-col items-center gap-0.5">
            <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-primary/8">
              <s.icon className="h-3.5 w-3.5 text-primary/60" />
            </div>
            <span className="text-[10px] text-muted-foreground/50">{s.label}</span>
          </div>
          {i < 5 && (
            <div className="w-3 h-px bg-primary/15 mx-0.5 mb-4" />
          )}
        </div>
      ))}
    </div>
  );
}

const TOUR_STEPS: TourStep[] = [
  {
    id: 1,
    icon: Sparkles,
    title: "上传一份材料，AI 帮你 6 步吃透",
    desc: "EduMerge 把你的 PDF、Word、PPT 自动拆解，生成笔记、导图、闪卡、测验和学习日志。从被动阅读变成主动学习。",
    position: "center",
    visual: <MiniFlow />,
  },
  {
    id: 2,
    icon: Upload,
    title: "在侧边栏上传文档",
    desc: "支持 PDF、Word、PPTX、TXT、图片等格式。上传后 AI 会自动提取文本、分类学科、切分段落并建立向量索引。",
    position: "left",
  },
  {
    id: 3,
    icon: Layers,
    title: "6 步学习路径，自由跳转",
    desc: "顶部的学习路径是你完整的知识加工流程。每一步都可以随时点击跳转，按照自己的节奏来。",
    position: "top",
  },
  {
    id: 4,
    icon: MessageSquare,
    title: "随时向 AI 提问",
    desc: "点击右上角消息按钮或右下角「Ask AI」，基于你的文档进行智能问答。每个回答都能追溯到原文出处。",
    position: "center",
  },
  {
    id: 5,
    icon: Sparkles,
    title: "准备好了，开始学习吧",
    desc: "上传你的第一份材料，让 AI 帮你从多个维度理解和掌握知识。",
    position: "center",
  },
];

interface Props {
  open: boolean;
  onClose: () => void;
  /** 当前用户 ID，用于按用户隔离引导状态 */
  userId?: number | null;
}

export function OnboardingTour({ open, onClose, userId }: Props) {
  const [step, setStep] = useState(0);
  const [exiting, setExiting] = useState(false);
  const cardRef = useRef<HTMLDivElement>(null);
  const closeBtnRef = useRef<HTMLButtonElement>(null);
  const current = TOUR_STEPS[step];
  const isLast = step === TOUR_STEPS.length - 1;
  const isFirst = step === 0;

  const finish = () => {
    localStorage.setItem(tourKey(userId), "1");
    setExiting(true);
    setTimeout(onClose, 250);
  };

  const handleNext = () => {
    if (isLast) {
      finish();
    } else {
      setStep((v) => v + 1);
    }
  };

  const handleSkip = () => finish();

  // Focus trap
  useEffect(() => {
    if (!open) return;
    closeBtnRef.current?.focus();

    const handleTab = (e: KeyboardEvent) => {
      if (e.key !== "Tab" || !cardRef.current) return;
      const focusable = cardRef.current.querySelectorAll<HTMLElement>(
        'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
      );
      if (focusable.length === 0) return;
      const first = focusable[0];
      const last = focusable[focusable.length - 1];
      if (e.shiftKey && document.activeElement === first) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && document.activeElement === last) {
        e.preventDefault();
        first.focus();
      }
    };
    window.addEventListener("keydown", handleTab);
    return () => window.removeEventListener("keydown", handleTab);
  }, [open, step]);

  // Keyboard: Arrow keys + Enter to advance
  useEffect(() => {
    if (!open) return;
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === "ArrowRight" || e.key === "Enter") handleNext();
      if (e.key === "ArrowLeft" && !isFirst) setStep((v) => v - 1);
      if (e.key === "Escape") handleSkip();
    };
    window.addEventListener("keydown", handleKey);
    return () => window.removeEventListener("keydown", handleKey);
  }, [open, step, isFirst, isLast]);

  if (!open) return null;

  const cardPosition = current.position === "left"
    ? "md:items-start md:pl-[280px]"
    : "items-center";

  return (
    <>
      {/* Backdrop */}
      <div
        className={cn(
          "fixed inset-0 z-[100] bg-background/85 backdrop-blur-md",
          exiting ? "animate-out fade-out duration-200" : "animate-in fade-in duration-300",
        )}
        onClick={handleSkip}
      />

      {/* Card area */}
      <div
        className={cn(
          "fixed inset-0 z-[101] flex flex-col justify-center p-4 sm:p-6 pointer-events-none",
          cardPosition,
          exiting ? "animate-out fade-out zoom-out-95 duration-200" : "animate-in fade-in zoom-in-95 duration-300",
        )}
      >
        <div
          ref={cardRef}
          role="dialog"
          aria-modal="true"
          aria-label={`使用引导 — 步骤 ${step + 1}`}
          className={cn(
            "relative w-full max-w-lg rounded-2xl overflow-hidden pointer-events-auto",
            "bg-card border border-border/60",
            "shadow-2xl shadow-black/[0.06] dark:shadow-black/30",
          )}
        >
          {/* ── 顶部品牌条 ── */}
          <div className="h-1.5 bg-gradient-to-r from-primary via-primary/80 to-primary/40" />

          {/* ── Header row ── */}
          <div className="flex items-center justify-between px-5 pt-4 pb-1">
            {/* ◆ 步骤点 — 菱形替代圆点，呼应 BrandMark */}
            <div className="flex items-center gap-1.5">
              {TOUR_STEPS.map((_, i) => (
                <span
                  key={i}
                  className={cn(
                    "transition-all duration-300 text-[8px]",
                    i === step
                      ? "text-primary scale-125"
                      : i < step
                        ? "text-primary/35"
                        : "text-muted-foreground/15",
                  )}
                >
                  ◆
                </span>
              ))}
            </div>
            <button
              ref={closeBtnRef}
              type="button"
              onClick={handleSkip}
              aria-label="关闭引导"
              className="flex h-8 w-8 items-center justify-center rounded-lg text-muted-foreground/50 hover:text-foreground hover:bg-muted transition-all"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          {/* ── Content ── */}
          <div className="px-5 sm:px-7 pt-6 pb-2">
            {/* Icon cluster */}
            <div className="mb-5">
              <div className="inline-flex h-14 w-14 items-center justify-center rounded-2xl bg-gradient-to-br from-primary/10 to-primary/5 ring-1 ring-primary/10">
                <current.icon className="h-7 w-7 text-primary" />
              </div>
            </div>

            {/* Title */}
            <h2 className="text-xl font-bold tracking-tight leading-snug">
              {current.title}
            </h2>

            {/* Description */}
            <p className="mt-2.5 text-sm text-muted-foreground leading-relaxed">
              {current.desc}
            </p>

            {/* Mini visual (if provided) */}
            {current.visual && (
              <div className="mt-4 pb-2">
                {current.visual}
              </div>
            )}
          </div>

          {/* ── Footer ── */}
          <div className="flex items-center justify-between px-5 sm:px-7 pb-5 pt-4">
            <button
              type="button"
              onClick={() => setStep((v) => Math.max(0, v - 1))}
              disabled={isFirst}
              className={cn(
                "flex items-center gap-1 rounded-lg px-3 py-1.5 text-sm font-medium transition-all min-h-[38px]",
                isFirst
                  ? "text-muted-foreground/25 cursor-not-allowed"
                  : "text-muted-foreground hover:text-foreground hover:bg-muted",
              )}
            >
              <ChevronLeft className="h-4 w-4" />
              上一步
            </button>

            <span className="text-xs text-muted-foreground/50 tabular-nums">
              {step + 1} / {TOUR_STEPS.length}
            </span>

            <div className="flex items-center gap-2">
              {!isLast && (
                <button
                  type="button"
                  onClick={handleSkip}
                  className="text-sm text-muted-foreground/50 hover:text-muted-foreground transition-colors px-2"
                >
                  跳过
                </button>
              )}
              <button
                type="button"
                onClick={handleNext}
                className={cn(
                  "flex items-center gap-1.5 rounded-lg px-4 py-1.5 text-sm font-medium transition-all min-h-[38px]",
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
        </div>
      </div>
    </>
  );
}

/** Check if onboarding has been completed for this user */
export function isOnboardingDone(userId?: number | null): boolean {
  if (typeof window === "undefined") return true;
  return localStorage.getItem(tourKey(userId)) === "1";
}

/** Reset onboarding (for testing or "show help" feature) */
export function resetOnboarding(userId?: number | null): void {
  localStorage.removeItem(tourKey(userId));
}
