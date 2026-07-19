"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";
import { Check, ChevronDown, type LucideIcon } from "lucide-react";

export interface StepDef {
  id: number;
  label: string;
  icon: LucideIcon;
}

interface LearningPathProps {
  steps: StepDef[];
  currentStep: number;
  completedSteps: Set<number>;
  onStepClick: (step: number) => void;
}

/**
 * 学习路径 — 章节标签式步骤导航
 *
 * 设计方向：精装书章节标签 / Chapter Tabs
 * - 每个步骤是一枚独立的「标签」，顶部色条指示完成状态
 * - 已完成：青柠色条 + 对勾，表示"已掌握"
 * - 进行中：赤陶色条 + 辉光，表示"正在加工"
 * - 待完成：弱色虚线，表示"尚未抵达"
 * - 标签之间用细线连接，完成区段为实线、待完成区段为虚线
 * - 折叠态保留紧凑药丸（空间节省方案，已足够好）
 */
export function LearningPath({ steps, currentStep, completedSteps, onStepClick }: LearningPathProps) {
  const [collapsed, setCollapsed] = useState(true);

  const currentStepDef = steps.find((s) => s.id === currentStep);
  const CurrentIcon = currentStepDef?.icon;

  // ═══════════════════════════════════════════
  // 折叠态 — 紧凑药丸（保留现有设计，已打磨到位）
  // ═══════════════════════════════════════════
  if (collapsed) {
    const completedCount = steps.filter((s) => completedSteps.has(s.id)).length;
    return (
      <div className="flex items-center justify-center px-3 py-2">
        <button
          type="button"
          onClick={() => setCollapsed(false)}
          className="group inline-flex items-center gap-2 rounded-full bg-muted/40 hover:bg-muted/70 backdrop-blur-sm border border-border/30 px-4 py-1.5 transition-all duration-200"
          title="展开学习路径"
        >
          {CurrentIcon && (
            <CurrentIcon className="h-3.5 w-3.5 text-primary/70 group-hover:text-primary transition-colors" />
          )}
          <span className="text-xs font-medium text-foreground/70 group-hover:text-foreground transition-colors">
            {currentStepDef?.label ?? ""}
          </span>
          {/* Progress dots */}
          <span className="inline-flex items-center gap-0.5">
            {steps.map((s) => (
              <span
                key={s.id}
                className={cn(
                  "h-2 w-2 rounded-full transition-colors",
                  completedSteps.has(s.id)
                    ? "bg-lime-500"
                    : s.id === currentStep
                      ? "bg-primary"
                      : "bg-muted-foreground/20",
                )}
              />
            ))}
          </span>
          <span className="text-xs text-muted-foreground/50 tabular-nums">
            {completedCount}/{steps.length}
          </span>
          <ChevronDown className="h-3 w-3 text-muted-foreground/30 group-hover:text-muted-foreground/60 transition-colors" />
        </button>
      </div>
    );
  }

  // ═══════════════════════════════════════════
  // 展开态 — 章节标签
  // ═══════════════════════════════════════════
  return (
    <nav className="relative flex items-center justify-center gap-0 px-4 md:px-8 py-3 md:py-4 overflow-x-auto animate-in fade-in slide-in-from-top-1 duration-300 ease-in-out">
      {/* Ambient spine line — 淡色横贯线，作为标签的「装订线」 */}
      <div className="absolute inset-x-8 md:inset-x-16 top-[calc(50%+2px)] -translate-y-1/2 h-px bg-gradient-to-r from-transparent via-border/40 to-transparent" />

      {steps.map((step, idx) => {
        const isCompleted = completedSteps.has(step.id);
        const isActive = currentStep === step.id;
        const nextCompleted = idx < steps.length - 1 && completedSteps.has(steps[idx + 1].id);

        return (
          <div key={step.id} className="flex items-center shrink-0 relative">
            {/* ── Step tab ── */}
            <button
              type="button"
              onClick={() => onStepClick(step.id)}
              className={cn(
                "relative flex flex-col items-center gap-1 md:gap-1.5 group transition-all duration-300 cursor-pointer",
                "min-w-[52px] md:min-w-[64px] min-h-[44px]",
                "px-2 py-1.5 rounded-xl",
                // Active: 微抬 + 暖底
                isActive && "-mt-1 bg-primary/5 ring-1 ring-primary/10",
                // Hover for pending
                !isActive && !isCompleted && "hover:bg-muted/40",
              )}
              aria-label={`步骤 ${step.id}：${step.label}${isCompleted ? '（已完成）' : isActive ? '（进行中）' : ''}`}
              aria-current={isActive ? "step" : undefined}
            >
              {/* ── 顶部色条 — 章节标签的核心标识 ── */}
              <div
                className={cn(
                  "h-[3px] rounded-full transition-all duration-500 ease-out",
                  isCompleted
                    ? "w-8 md:w-10 bg-lime-500/60"
                    : isActive
                      ? cn("w-9 md:w-11 bg-primary shadow-[0_0_10px] shadow-primary/40", "animate-tab-glow")
                      : "w-5 md:w-7 bg-muted-foreground/12 group-hover:bg-muted-foreground/20 group-hover:w-6 md:group-hover:w-8",
                )}
              />

              {/* ── 图标 — 替代圆形的方形标签 ── */}
              <div
                className={cn(
                  "flex h-9 w-9 md:h-10 md:w-10 items-center justify-center rounded-lg transition-all duration-300",
                  isCompleted && "bg-lime-500/10 text-lime-600 dark:text-lime-400",
                  isActive && "bg-primary/10 text-primary shadow-[0_0_18px_-6px] shadow-primary/40",
                  !isCompleted && !isActive && "text-muted-foreground/25 group-hover:text-muted-foreground/45 group-hover:bg-muted/50",
                )}
              >
                {isCompleted ? (
                  <Check className="h-[18px] w-[18px] md:h-5 md:w-5" strokeWidth={2.5} />
                ) : (
                  <step.icon className="h-[18px] w-[18px] md:h-5 md:w-5 transition-colors" />
                )}
              </div>

              {/* ── 标签文字 ── */}
              <span
                className={cn(
                  "text-xs font-medium transition-colors whitespace-nowrap",
                  isActive && "text-foreground",
                  isCompleted && "text-lime-700/80 dark:text-lime-500/80",
                  !isActive && !isCompleted && "text-muted-foreground/35 group-hover:text-muted-foreground/60",
                )}
              >
                {step.label}
              </span>

              {/* ── 步骤编号 — 微小、低对比度 ── */}
              <span
                className={cn(
                  "text-[10px] tabular-nums font-medium",
                  isActive ? "text-primary/50" : isCompleted ? "text-lime-600/40" : "text-muted-foreground/20",
                )}
              >
                {step.id}
              </span>
            </button>

            {/* ── 标签间连接 ── */}
            {idx < steps.length - 1 && (
              <div className="flex items-center shrink-0 px-0.5 md:px-1 relative z-10">
                {/* 实线：已完成 → 已完成 */}
                {isCompleted && nextCompleted && (
                  <div className="w-6 sm:w-8 md:w-12 h-px bg-lime-500/40 rounded-full" />
                )}
                {/* 渐变：已完成 → 进行中/待完成 */}
                {isCompleted && !nextCompleted && (
                  <div className="w-6 sm:w-8 md:w-12 h-px rounded-full bg-gradient-to-r from-lime-500/40 via-lime-500/20 to-muted-foreground/10" />
                )}
                {/* 虚线：进行中/待完成之间 */}
                {!isCompleted && (
                  <div className="w-6 sm:w-8 md:w-12 h-px rounded-full bg-muted-foreground/10" />
                )}
              </div>
            )}
          </div>
        );
      })}

      {/* ── 收起按钮 ── */}
      <button
        type="button"
        onClick={() => setCollapsed(true)}
        className="absolute right-2 top-1/2 -translate-y-1/2 flex min-w-[44px] min-h-[44px] items-center justify-center rounded-full bg-muted/40 hover:bg-muted/70 text-muted-foreground/40 hover:text-foreground transition-all"
        title="收起学习路径"
        aria-label="收起学习路径"
      >
        <ChevronDown className="h-3.5 w-3.5 rotate-180" />
      </button>
    </nav>
  );
}
