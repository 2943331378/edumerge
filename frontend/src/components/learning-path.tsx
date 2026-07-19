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
 * 学习路径 — 精简章节标签
 *
 * 设计方向：书的章节目录 / Chapter Spine
 * - 每个步骤是一条横向标签条：图标 + 编号.标签
 * - 状态通过图标容器底部色条传达（完成=青柠, 当前=赤陶辉光, 待定=弱灰）
 * - 标签间用细连接线串联
 * - 折叠态：紧凑药丸（空间节省）
 */
export function LearningPath({ steps, currentStep, completedSteps, onStepClick }: LearningPathProps) {
  const [collapsed, setCollapsed] = useState(true);

  const currentStepDef = steps.find((s) => s.id === currentStep);
  const CurrentIcon = currentStepDef?.icon;

  // ═══ 折叠态 — 紧凑药丸 ═══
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

  // ═══ 展开态 — 精简章节标签 ═══
  return (
    <nav className="relative flex items-center justify-center gap-0 px-4 md:px-8 py-2 md:py-2.5 overflow-x-auto animate-in fade-in slide-in-from-top-1 duration-200 ease-out">
      {/* Ambient spine — 标签下方淡色横贯装订线 */}
      <div className="absolute inset-x-8 md:inset-x-16 bottom-2 h-px bg-gradient-to-r from-transparent via-border/30 to-transparent" />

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
                "relative flex items-center gap-2 md:gap-2.5 px-2.5 py-1.5 rounded-lg",
                "min-w-[44px] min-h-[44px]",
                "transition-all duration-300 cursor-pointer group",
                isActive
                  ? "bg-primary/5 ring-1 ring-primary/15"
                  : isCompleted
                    ? "hover:bg-lime-500/5"
                    : "hover:bg-muted/50",
              )}
              aria-label={`步骤 ${step.id}：${step.label}${isCompleted ? '（已完成）' : isActive ? '（进行中）' : ''}`}
              aria-current={isActive ? "step" : undefined}
            >
              {/* ── 图标容器 — 底部色条替代顶部色条，更紧凑 ── */}
              <div className="relative flex flex-col items-center shrink-0">
                <div
                  className={cn(
                    "flex h-8 w-8 md:h-9 md:w-9 items-center justify-center rounded-lg transition-all duration-300",
                    isCompleted && "bg-lime-500/10 text-lime-600 dark:text-lime-400",
                    isActive && "bg-primary/10 text-primary shadow-[0_0_14px_-4px] shadow-primary/30",
                    !isCompleted && !isActive && "text-muted-foreground/35 group-hover:text-muted-foreground/55 group-hover:bg-muted/40",
                  )}
                >
                  {isCompleted ? (
                    <Check className="h-4 w-4 md:h-[18px] md:w-[18px]" strokeWidth={2.5} />
                  ) : (
                    <step.icon className="h-4 w-4 md:h-[18px] md:w-[18px] transition-colors" />
                  )}
                </div>
                {/* ── 底部状态条 — 3px 高，紧贴图标下方 ── */}
                <div
                  className={cn(
                    "h-[3px] rounded-full mt-1 transition-all duration-500 ease-out",
                    isCompleted
                      ? "w-6 md:w-7 bg-lime-500/50"
                      : isActive
                        ? cn("w-6 md:w-7 bg-primary shadow-[0_0_8px] shadow-primary/30", "animate-tab-glow")
                        : "w-4 md:w-5 bg-muted-foreground/12 group-hover:bg-muted-foreground/20",
                  )}
                />
              </div>

              {/* ── 编号 + 标签 — 合并为一行 ── */}
              <div className="flex flex-col min-w-0">
                <span
                  className={cn(
                    "text-xs font-medium transition-colors whitespace-nowrap leading-tight",
                    isActive && "text-foreground",
                    isCompleted && "text-lime-700/80 dark:text-lime-500/80",
                    !isActive && !isCompleted && "text-muted-foreground/45 group-hover:text-muted-foreground/70",
                  )}
                >
                  {step.label}
                </span>
                <span
                  className={cn(
                    "text-[10px] tabular-nums font-medium leading-tight",
                    isActive ? "text-primary/50" : isCompleted ? "text-lime-600/40" : "text-muted-foreground/25",
                  )}
                >
                  步骤 {step.id}
                </span>
              </div>
            </button>

            {/* ── 步骤间连接 ── */}
            {idx < steps.length - 1 && (
              <div
                className={cn(
                  "shrink-0 mx-0.5 md:mx-1 h-px transition-all duration-500",
                  isCompleted && nextCompleted
                    ? "w-4 sm:w-6 md:w-8 bg-lime-500/40"
                    : isCompleted && !nextCompleted
                      ? "w-4 sm:w-6 md:w-8 bg-gradient-to-r from-lime-500/40 to-muted-foreground/12"
                      : "w-4 sm:w-6 md:w-8 bg-muted-foreground/10",
                )}
              />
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
