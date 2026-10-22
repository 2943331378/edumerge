"use client";

import { useEffect, useState, useRef } from "react";
import { cn } from "@/lib/utils";
import { RotateCw, XCircle, CheckCircle2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { ThinkingBookLoader } from "@/components/brand/ThinkingBookLoader";

export interface GenerationPhase {
  key: string;
  label: string;
  detail?: string;
}

export interface GenerationProgressProps {
  /** 生成阶段定义 */
  phases: GenerationPhase[];
  /** 标题，如「正在生成学习笔记」 */
  title: string;
  /** 生成状态 */
  status: "running" | "success" | "error";
  /** 取消回调 */
  onCancel?: () => void;
  /** 成功时显示的消息 */
  successMessage?: string;
  /** 错误消息 */
  errorMessage?: string;
  /** 失败时的重试回调 — 三态规范：错误态必须给下一步动作 */
  onRetry?: () => void;
  /** 预计耗时提示（F2-021）：叙事下方一行，如「预计 1-3 分钟，期间可自由切换步骤」 */
  etaHint?: string;
  /** 自定义子内容（如显示已生成数量） */
  children?: React.ReactNode;
}

/**
 * 通用生成进度组件 — 阶段叙事 + 取消
 *
 * 设计原则：
 * - 用阶段文案替代空转 spinner，让用户知道「AI 在干什么」
 * - 禁止假进度条 — 不显示百分比，阶段用淡入过渡
 * - 阶段自动轮播（5s/阶段），API 返回时立即跳转到结果
 */
export function GenerationProgress({
  phases,
  title,
  status,
  onCancel,
  successMessage,
  errorMessage,
  onRetry,
  etaHint,
  children,
}: GenerationProgressProps) {
  const [phaseIndex, setPhaseIndex] = useState(0);
  const timerRef = useRef<ReturnType<typeof setInterval> | null>(null);
  const mountedRef = useRef(true);

  // 阶段自动轮播（仅在 running 状态）
  useEffect(() => {
    mountedRef.current = true;
    if (status !== "running") return;

    setPhaseIndex(0);
    const interval = setInterval(() => {
      if (!mountedRef.current) return;
      setPhaseIndex((prev) => {
        const next = prev + 1;
        // 循环回到第一阶段，给 LLM 更多时间
        return next < phases.length ? next : 0;
      });
    }, 4500);

    timerRef.current = interval;
    return () => {
      mountedRef.current = false;
      if (timerRef.current) clearInterval(timerRef.current);
    };
  }, [status, phases.length]);

  const currentPhase = phases[phaseIndex] ?? phases[0];

  return (
    <div className="flex flex-col items-center justify-center gap-6 py-10 px-4 md:py-16">
      {/* 状态图标区 */}
      <div className="relative">
        {status === "running" && (
          /* 品牌动效：手绘「思考的书」— 云朵泡三点跳动 + 墨线书 */
          <ThinkingBookLoader className="h-[96px] w-auto" />
        )}
        {status === "success" && (
          <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-teal-500/10">
            <CheckCircle2 className="h-7 w-7 text-teal-600 dark:text-teal-400" />
          </div>
        )}
        {status === "error" && (
          <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-destructive/10">
            <XCircle className="h-7 w-7 text-destructive" />
          </div>
        )}
      </div>

      {/* 标题 */}
      <div className="text-center space-y-1">
        <h3 className="text-base font-semibold text-foreground">{title}</h3>
        {status === "running" && etaHint && (
          <p className="text-[11px] text-muted-foreground/60">{etaHint}</p>
        )}
        {status === "running" && currentPhase && (
          <p className="text-sm text-muted-foreground animate-in fade-in duration-300">
            {currentPhase.label}
          </p>
        )}
        {status === "success" && successMessage && (
          <p className="text-sm text-muted-foreground">{successMessage}</p>
        )}
        {status === "error" && errorMessage && (
          <p className="text-sm text-destructive">{errorMessage}</p>
        )}
      </div>

      {/* 错误恢复路径 — 重试（三态规范：错误必须可操作） */}
      {status === "error" && onRetry && (
        <Button variant="outline" size="sm" className="rounded-xl gap-1.5" onClick={onRetry}>
          <RotateCw className="h-3.5 w-3.5" />
          重新生成
        </Button>
      )}

      {/* 阶段指示器（仅 running 状态） */}
      {status === "running" && phases.length > 1 && (
        <div className="flex items-center gap-1.5">
          {phases.map((phase, i) => (
            <div key={phase.key} className="flex items-center gap-1.5">
              <div
                className={cn(
                  "h-1.5 rounded-full transition-all duration-500",
                  i === phaseIndex
                    ? "w-7 bg-primary"
                    : i < phaseIndex
                      ? "w-1.5 bg-primary/30"
                      : "w-1.5 bg-muted-foreground/15",
                )}
              />
            </div>
          ))}
        </div>
      )}

      {/* 自定义子内容（如进度详情） */}
      {children && <div className="w-full max-w-sm">{children}</div>}

      {/* 取消按钮（仅 running 状态） */}
      {status === "running" && onCancel && (
        <button
          type="button"
          onClick={onCancel}
          className="inline-flex items-center gap-1.5 rounded-lg border border-border/50 px-3 py-1.5 text-xs text-muted-foreground hover:text-destructive hover:border-destructive/30 hover:bg-destructive/5 transition-all"
        >
          <XCircle className="h-3.5 w-3.5" />
          取消生成
        </button>
      )}

      {/* D3: 移动端生成提示 */}
      {status === "running" && typeof window !== "undefined" && window.innerWidth < 768 && (
        <p className="text-[11px] text-muted-foreground/40 text-center max-w-xs">
          生成完成后可在手机上复习。如需大量生成，建议在电脑端操作以获得更好体验。
        </p>
      )}
    </div>
  );
}

/** 笔记生成阶段 */
export const NOTE_PHASES: GenerationPhase[] = [
  { key: "structure", label: "正在提取文档结构…", detail: "识别章节标题与段落层级" },
  { key: "concepts", label: "正在识别关键概念…", detail: "提取核心术语与定义" },
  { key: "formulas", label: "正在整理公式与案例…", detail: "关联数学公式与典型例题" },
  { key: "format", label: "正在排版润色…", detail: "组织为结构化学习笔记" },
];

/** 闪卡生成阶段 */
export const FLASHCARD_PHASES: GenerationPhase[] = [
  { key: "analyze", label: "正在分析关键概念…", detail: "识别适合制作卡片的知识点" },
  { key: "generate", label: "正在生成问答对…", detail: "正面问题 + 反面答案" },
  { key: "dedup", label: "正在去重检查…", detail: "跳过与已有卡片重复的内容" },
  { key: "format", label: "正在整理输出…", detail: "格式化闪卡内容" },
];

/** 测验生成阶段 */
export const QUIZ_PHASES: GenerationPhase[] = [
  { key: "analyze", label: "正在分析考点分布…", detail: "识别适合出题的知识范围" },
  { key: "generate", label: "正在生成题目…", detail: "选择题 + 填空题" },
  { key: "validate", label: "正在校验难度与答案…", detail: "确保选项合理、答案正确" },
  { key: "format", label: "正在整理试卷…", detail: "格式化测验题组" },
];

/** 思维导图生成阶段 */
export const MINDMAP_PHASES: GenerationPhase[] = [
  { key: "nodes", label: "正在提取知识节点…", detail: "识别核心概念与子主题" },
  { key: "relations", label: "正在构建层级关系…", detail: "父节点 → 子节点 → 叶子" },
  { key: "layout", label: "正在布局可视化…", detail: "计算节点位置与连线" },
];
