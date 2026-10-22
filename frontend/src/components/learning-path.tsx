"use client";

import { useState, useMemo } from "react";
import { cn } from "@/lib/utils";
import { Check, ChevronDown, BookOpen, Brain, Archive, type LucideIcon } from "lucide-react";

export interface StepDef {
  id: number;
  label: string;
  icon: LucideIcon;
}

interface PhaseDef {
  key: string;
  label: string;
  shortLabel: string;
  icon: LucideIcon;
  stepIds: number[];
  desc: string;
}

const PHASES: PhaseDef[] = [
  { key: "understand", label: "读懂", shortLabel: "读", icon: BookOpen, stepIds: [1, 2, 3], desc: "大纲 · 笔记 · 导图" },
  { key: "remember", label: "记住", shortLabel: "记", icon: Brain, stepIds: [4, 5], desc: "闪卡 · 测验" },
  { key: "internalize", label: "沉淀", shortLabel: "思", icon: Archive, stepIds: [6], desc: "学习日志" },
];

function getPhaseForStep(stepId: number): PhaseDef | undefined {
  return PHASES.find((p) => p.stepIds.includes(stepId));
}

interface LearningPathProps {
  steps: StepDef[];
  currentStep: number;
  completedSteps: Set<number>;
  /** 生成中的步骤（缓存层任务状态）— 呼吸环指示，跨步骤可见 */
  generatingSteps?: Set<number>;
  onStepClick: (step: number) => void;
}

/**
 * 学习路径 — 三阶段：「读懂 → 记住 → 沉淀」
 *
 * 设计方向：信息降噪
 * - 折叠态：3 个阶段标签 + 当前子步骤高亮
 * - 展开态：6 步细项，按阶段分组
 * - 阶段完成态：该阶段内全部子步完成才亮「完成」
 * - 生成中：对应步骤呼吸环（animate-tab-glow），后台任务跨步骤可见
 */
export function LearningPath({ steps, currentStep, completedSteps, generatingSteps, onStepClick }: LearningPathProps) {
  const [collapsed, setCollapsed] = useState(true);

  const currentPhase = getPhaseForStep(currentStep);

  // 阶段完成状态
  const phaseStatus = useMemo(() => {
    return PHASES.map((phase) => {
      const total = phase.stepIds.length;
      const done = phase.stepIds.filter((id) => completedSteps.has(id)).length;
      return { ...phase, done, total, isComplete: done === total };
    });
  }, [completedSteps]);

  // ═══ 折叠态 — 3 阶段标签 ═══
  if (collapsed) {
    return (
      <div className="flex items-center justify-center px-3 py-2">
        <button
          type="button"
          onClick={() => setCollapsed(false)}
          className="group inline-flex items-center gap-1.5 rounded-full bg-muted/40 hover:bg-muted/70 backdrop-blur-sm border border-border/30 px-3 py-1.5 transition-all duration-200"
          title="展开学习路径"
        >
          {phaseStatus.map((phase, i) => {
            const isCurrent = phase.key === currentPhase?.key;
            const Icon = phase.icon;
            return (
              <span key={phase.key} className="flex items-center gap-1">
                {i > 0 && (
                  <ChevronDown className="h-2.5 w-2.5 -rotate-90 text-muted-foreground/20" />
                )}
                <span
                  className={cn(
                    "flex items-center gap-1 rounded-full px-2 py-0.5 transition-colors",
                    isCurrent && "bg-primary/10",
                  )}
                >
                  <Icon
                    className={cn(
                      "h-3 w-3 transition-colors",
                      phase.isComplete
                        ? "text-emerald-500"
                        : isCurrent
                          ? "text-primary"
                          : "text-muted-foreground/35",
                    )}
                  />
                  <span
                    className={cn(
                      "text-xs font-medium transition-colors",
                      phase.isComplete
                        ? "text-emerald-600 dark:text-emerald-400"
                        : isCurrent
                          ? "text-primary"
                          : "text-muted-foreground/50",
                    )}
                  >
                    {phase.label}
                  </span>
                  {/* 完成勾 + 计数点 */}
                  <span className="flex items-center gap-0.5 ml-0.5">
                    {phase.stepIds.map((sid) => (
                      <span
                        key={sid}
                        className={cn(
                          "h-2 w-2 rounded-full transition-colors",
                          completedSteps.has(sid)
                            ? "bg-emerald-500"
                            : generatingSteps?.has(sid)
                              ? "bg-primary animate-tab-glow"
                              : sid === currentStep && isCurrent
                                ? "bg-primary"
                                : "bg-muted-foreground/40",
                        )}
                      />
                    ))}
                  </span>
                </span>
              </span>
            );
          })}
          <ChevronDown className="h-3 w-3 text-muted-foreground/30 group-hover:text-muted-foreground/60 transition-colors ml-0.5" />
        </button>
      </div>
    );
  }

  // ═══ 展开态 — 3 阶段分组 ═══
  return (
    <nav className="relative flex flex-col items-center py-2 animate-in fade-in slide-in-from-top-1 duration-200 ease-out">
      {/* 阶段分组容器 */}
      <div className="flex items-start gap-1 md:gap-2 px-2 md:px-4">
        {phaseStatus.map((phase) => {
          const isCurrentPhase = phase.key === currentPhase?.key;
          const phaseSteps = phase.stepIds.map((id) => steps.find((s) => s.id === id)!);

          return (
            <div
              key={phase.key}
              className={cn(
                "flex flex-col items-center rounded-xl px-2 py-2 min-w-[100px] md:min-w-[130px]",
                "transition-all duration-300",
                isCurrentPhase
                  ? "bg-primary/5 ring-1 ring-primary/10"
                  : "hover:bg-muted/30",
              )}
            >
              {/* 阶段标题 */}
              <div className="flex items-center gap-1.5 mb-1.5">
                <phase.icon
                  className={cn(
                    "h-3.5 w-3.5",
                    phase.isComplete
                      ? "text-emerald-500"
                      : isCurrentPhase
                        ? "text-primary/70"
                        : "text-muted-foreground/30",
                  )}
                />
                <span
                  className={cn(
                    "text-[11px] font-semibold tracking-wide uppercase",
                    phase.isComplete
                      ? "text-emerald-600/70 dark:text-emerald-400/60"
                      : isCurrentPhase
                        ? "text-foreground/70"
                        : "text-muted-foreground/40",
                  )}
                >
                  {phase.label}
                </span>
                {phase.isComplete && (
                  <Check className="h-3 w-3 text-emerald-500" strokeWidth={2.5} />
                )}
              </div>

              {/* 阶段描述 */}
              <span className="text-[11px] text-muted-foreground/35 mb-2">{phase.desc}</span>

              {/* 子步骤 */}
              <div className="flex items-center gap-1">
                {phaseSteps.map((step) => {
                  if (!step) return null;
                  const isCompleted = completedSteps.has(step.id);
                  const isActive = currentStep === step.id;
                  const isGenerating = generatingSteps?.has(step.id) ?? false;
                  const StepIcon = step.icon;

                  return (
                    <button
                      key={step.id}
                      type="button"
                      onClick={() => onStepClick(step.id)}
                      className={cn(
                        "relative flex flex-col items-center gap-1 rounded-lg px-2 py-1.5",
                        "min-w-[40px] min-h-[52px]",
                        "transition-all duration-200 cursor-pointer",
                        isActive && "bg-primary/10",
                        isCompleted && !isActive && "hover:bg-emerald-500/5",
                        !isCompleted && !isActive && "hover:bg-muted/40",
                      )}
                      aria-label={`步骤 ${step.id}：${step.label}${isCompleted ? '（已完成）' : isGenerating ? '（生成中）' : isActive ? '（进行中）' : ''}`}
                      aria-current={isActive ? "step" : undefined}
                    >
                      {/* 图标 */}
                      <div
                        className={cn(
                          "flex h-7 w-7 items-center justify-center rounded-lg transition-all duration-300",
                          isCompleted && "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400",
                          isActive && "bg-primary/10 text-primary shadow-[0_0_10px_-3px] shadow-primary/25",
                          isGenerating && !isCompleted && "text-primary/70 animate-tab-glow",
                          !isCompleted && !isActive && !isGenerating && "text-muted-foreground/30 group-hover:text-muted-foreground/50",
                        )}
                      >
                        {isCompleted ? (
                          <Check className="h-3.5 w-3.5" strokeWidth={2.5} />
                        ) : (
                          <StepIcon className="h-3.5 w-3.5" />
                        )}
                      </div>
                      {/* 标签 */}
                      <span
                        className={cn(
                          "text-[11px] font-medium leading-tight whitespace-nowrap transition-colors",
                          isActive && "text-foreground",
                          isGenerating && !isActive && "text-primary/70",
                          isCompleted && "text-emerald-700/80 dark:text-emerald-500/80",
                          !isActive && !isCompleted && !isGenerating && "text-muted-foreground/40",
                        )}
                      >
                        {step.label}
                      </span>
                      {/* 底部指示条 */}
                      <div
                        className={cn(
                          "h-[2px] rounded-full w-5 transition-all duration-500",
                          isCompleted
                            ? "bg-emerald-500/40"
                            : isActive
                              ? "bg-primary shadow-[0_0_6px] shadow-primary/20"
                              : isGenerating
                                ? "bg-primary/60 animate-tab-glow"
                                : "bg-transparent",
                        )}
                      />
                    </button>
                  );
                })}
              </div>
            </div>
          );
        })}
      </div>

      {/* ── 收起按钮 ── */}
      <button
        type="button"
        onClick={() => setCollapsed(true)}
        className="mt-1 flex min-w-[44px] min-h-[32px] items-center justify-center rounded-full hover:bg-muted/40 text-muted-foreground/30 hover:text-muted-foreground/60 transition-all"
        title="收起学习路径"
        aria-label="收起学习路径"
      >
        <ChevronDown className="h-3.5 w-3.5 rotate-180" />
      </button>
    </nav>
  );
}
