"use client";

import { useEffect, useState } from "react";
import { CheckCircle2, FileText, Layers } from "lucide-react";
import { cn } from "@/lib/utils";

/** 处理阶段定义 */
const PROCESSING_STAGES = [
  { key: "UPLOADING", label: "上传", desc: "接收文件" },
  { key: "PROCESSING", label: "解析", desc: "提取文本 & 向量化" },
  { key: "COMPLETED", label: "就绪", desc: "可以开始学习" },
] as const;

/** 等待时的轻松文案 */
const PROCESSING_TIPS = [
  "AI 正在逐页阅读你的文档",
  "正在把文档拆解成知识碎片",
  "向量化进行中，让机器也能「理解」文字",
  "处理完成后可以生成笔记、闪卡、测验",
  "每个文本片段都会被转化为 1024 维向量",
  "文档越复杂，拆解越精细",
];

/** 文档处理进度卡片 */
export function ProcessingStatusCard({ fileName, status, chunkCount }: {
  fileName: string;
  status: string;
  chunkCount: number | null;
}) {
  const activeIdx = status === "UPLOADING" ? 0 : status === "COMPLETED" ? 2 : 1;
  const [tipIdx, setTipIdx] = useState(() => Math.floor(Math.random() * PROCESSING_TIPS.length));
  useEffect(() => {
    if (status === "COMPLETED") return;
    const t = setInterval(() => setTipIdx((v) => (v + 1) % PROCESSING_TIPS.length), 3500);
    return () => clearInterval(t);
  }, [status]);

  return (
    <div className="w-full max-w-sm">
      {/* 主卡片 */}
      <div className="relative overflow-hidden rounded-2xl border border-amber-200/40 dark:border-amber-500/10 bg-gradient-to-b from-amber-50/80 to-orange-50/40 dark:from-amber-950/20 dark:to-orange-950/10 p-6">
        {/* 背景装饰 */}
        <div className="absolute top-0 right-0 w-32 h-32 bg-gradient-to-bl from-amber-200/20 dark:from-amber-500/5 to-transparent rounded-bl-full" />
        <div className="absolute bottom-0 left-0 w-24 h-24 bg-gradient-to-tr from-orange-200/15 dark:from-orange-500/5 to-transparent rounded-tr-full" />

        {/* 文件名 */}
        <div className="relative text-center mb-6">
          <p className="text-xs text-amber-600/60 dark:text-amber-400/40 uppercase tracking-wider font-medium mb-1">处理中</p>
          <h3 className="text-sm font-brand-heading text-foreground truncate px-4">
            {fileName}
          </h3>
        </div>

        {/* 中央动画区域 — 精简为 2 个常驻动画（外轨道 + 中心呼吸），降低移动端注意力税与耗电 */}
        <div className="relative flex items-center justify-center h-28 mb-6">
          {/* 轨道环 */}
          <div className="absolute inset-0 flex items-center justify-center">
            <div className="w-24 h-24 rounded-full border border-dashed border-amber-300/30 dark:border-amber-500/15 animate-[spin_12s_linear_infinite]" />
          </div>
          {/* 中心图标 */}
          <div className="relative z-10">
            <div className="h-14 w-14 rounded-xl bg-muted dark:bg-muted flex items-center justify-center shadow-sm">
              {status === "COMPLETED" ? (
                <CheckCircle2 className="h-6 w-6 text-emerald-600 dark:text-emerald-400" />
              ) : (
                <FileText className="h-6 w-6 text-blue-400 animate-pulse" />
              )}
            </div>
          </div>
        </div>

        {/* 垂直步骤 */}
        <div className="relative space-y-0">
          {PROCESSING_STAGES.map((stage, i) => {
            const isActive = i === activeIdx;
            const isDone = i < activeIdx;
            const isLast = i === PROCESSING_STAGES.length - 1;
            return (
              <div key={stage.key} className="flex items-start gap-3">
                {/* 竖线 + 圆点 */}
                <div className="flex flex-col items-center">
                  <div className={cn(
                    "w-2 h-2 rounded-full transition-all duration-500 shrink-0",
                    isDone ? "bg-emerald-500 dark:bg-emerald-400" : isActive ? "bg-blue-400 dark:bg-blue-400 shadow-sm shadow-blue-400/30" : "bg-muted-foreground/15",
                  )} />
                  {!isLast && (
                    <div className={cn(
                      "w-px h-6 transition-colors duration-500",
                      isDone ? "bg-emerald-300 dark:bg-emerald-700" : "bg-muted-foreground/10",
                    )} />
                  )}
                </div>
                {/* 文字 */}
                <div className="pb-4 -mt-0.5">
                  <p className={cn(
                    "text-xs font-medium transition-colors duration-300",
                    isActive ? "text-blue-600 dark:text-blue-300" : isDone ? "text-emerald-700 dark:text-emerald-400" : "text-muted-foreground/40",
                  )}>
                    {stage.label}
                    <span className={cn(
                      "ml-1.5 font-normal",
                      isActive ? "text-blue-500/60 dark:text-blue-400/50" : isDone ? "text-emerald-600/50 dark:text-emerald-400/40" : "text-muted-foreground/25",
                    )}>
                      {stage.desc}
                    </span>
                  </p>
                  {/* 阶段提示 */}
                  {isActive && (
                    <p className="text-[11px] text-amber-600/40 dark:text-amber-400/30 mt-0.5">
                      {stage.key === "UPLOADING" ? "正在接收文件..." : stage.key === "PROCESSING" ? "提取文本 & 向量化中..." : "所有处理已完成"}
                    </p>
                  )}
                </div>
              </div>
            );
          })}
        </div>

        {/* chunk 计数 */}
        {chunkCount != null && chunkCount > 0 && (
          <div className="flex items-center justify-center gap-2 py-2 px-3 rounded-lg bg-amber-100/40 dark:bg-amber-900/10 border border-amber-200/30 dark:border-amber-500/10">
            <Layers className="h-3 w-3 text-amber-600/50 dark:text-amber-400/40" />
            <p className="text-xs text-amber-700/70 dark:text-amber-300/50">
              已切分 <span className="font-semibold text-amber-800 dark:text-amber-200">{chunkCount}</span> 个文本片段
            </p>
          </div>
        )}
      </div>

      {/* 轮播文案 */}
      {status !== "COMPLETED" && (
        <p className="text-center text-xs text-muted-foreground/40 mt-4 animate-in fade-in duration-500" key={tipIdx}>
          {PROCESSING_TIPS[tipIdx]}
        </p>
      )}
    </div>
  );
}

