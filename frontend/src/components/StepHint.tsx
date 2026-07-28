"use client";

import { cn } from "@/lib/utils";
import {
  X, Upload, NotebookText, GitFork, Layers, HelpCircle, BookOpen,
} from "lucide-react";

const HINT_KEY_PREFIX = "edumerge_step_hint_";

interface StepHintDef {
  icon: React.ElementType;
  label: string;
  desc: string;
}

const STEP_HINTS: Record<number, StepHintDef> = {
  1: {
    icon: Upload,
    label: "文档大纲",
    desc: "上传材料后 AI 自动解析章节结构，勾选章节可定向生成内容",
  },
  2: {
    icon: NotebookText,
    label: "学习笔记",
    desc: "AI 生成结构化笔记（概念、推导、案例），支持 Markdown 导出",
  },
  3: {
    icon: GitFork,
    label: "思维导图",
    desc: "将知识结构可视化为导图，节点可拖拽，支持暗黑模式 PNG 导出",
  },
  4: {
    icon: Layers,
    label: "闪卡记忆",
    desc: "AI 生成正反面闪卡，SM-2 算法安排复习，支持预览编辑",
  },
  5: {
    icon: HelpCircle,
    label: "测验巩固",
    desc: "AI 生成选择题和填空题，错题自动收录错题本",
  },
  6: {
    icon: BookOpen,
    label: "学习日志",
    desc: "记录学习洞察，AI 从对话中自动提取要点",
  },
};

interface Props {
  step: number;
  visible: boolean;
  onDismiss: () => void;
}

export function StepHint({ step, visible, onDismiss }: Props) {
  const hint = STEP_HINTS[step];
  if (!hint || !visible) return null;

  return (
    <div className="shrink-0 px-3 md:px-4 pt-2">
      <div className={cn(
        "flex items-center gap-2.5 rounded-lg border border-primary/10 bg-primary/5 px-3 py-1.5",
        "animate-in fade-in slide-in-from-top-2 duration-300",
      )}>
        <hint.icon className="h-3.5 w-3.5 text-primary/60 shrink-0" />
        <p className="text-xs text-foreground/80 flex-1 min-w-0 truncate">
          <span className="font-medium">{hint.label}</span>
          <span className="text-muted-foreground"> · {hint.desc}</span>
        </p>
        <button
          type="button"
          onClick={onDismiss}
          aria-label="关闭提示"
          className="flex h-6 w-6 items-center justify-center rounded text-muted-foreground/30 hover:text-foreground hover:bg-muted/50 transition-colors shrink-0"
        >
          <X className="h-3 w-3" />
        </button>
      </div>
    </div>
  );
}

/** Check if a step hint has been dismissed */
export function isStepHintDismissed(step: number): boolean {
  if (typeof window === "undefined") return true;
  return localStorage.getItem(`${HINT_KEY_PREFIX}${step}`) === "1";
}

/** Dismiss a step hint */
export function dismissStepHint(step: number): void {
  localStorage.setItem(`${HINT_KEY_PREFIX}${step}`, "1");
}

/** Reset all step hints (for testing) */
export function resetStepHints(): void {
  for (let i = 1; i <= 6; i++) {
    localStorage.removeItem(`${HINT_KEY_PREFIX}${i}`);
  }
}
