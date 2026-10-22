"use client";

import { useEffect, useState } from "react";
import { cn } from "@/lib/utils";
import { request } from "@/lib/api";
import { StateBlock } from "@/components/ui/state-block";
import { Loader2 } from "lucide-react";

/** 与后端 ChapterMasteryResponse 对齐（GET /stats/documents/{docId}/chapters） */
export type ChapterStatus = "NO_QUESTIONS" | "NOT_PRACTICED" | "LEARNING" | "MASTERED";

export interface ChapterNode {
  sectionId: string | null;
  title: string;
  level: number;
  questionCount: number;
  answered: number;
  wrong: number;
  /** 正确率 0-100；未作答为 null */
  accuracy: number | null;
  cardCount: number;
  dueCards: number;
  status: ChapterStatus;
  children: ChapterNode[];
}

export interface ChapterMasteryResponse {
  docId: number;
  docName: string;
  hasOutline: boolean;
  totalQuestions: number;
  answeredQuestions: number;
  unmappedQuestions: number;
  unmappedCards: number;
  chapters: ChapterNode[];
}

/** 章节树先序展开，带深度（用于缩进） */
export function flattenChapters(
  nodes: ChapterNode[] | null | undefined,
  depth = 0,
): { node: ChapterNode; depth: number }[] {
  const out: { node: ChapterNode; depth: number }[] = [];
  for (const n of nodes ?? []) {
    out.push({ node: n, depth });
    out.push(...flattenChapters(n.children, depth + 1));
  }
  return out;
}

/** 状态展示元信息：未练习与已掌握使用不同语义色，暂无题目弱化显示 */
export function chapterStatusMeta(status: ChapterStatus): { label: string; className: string } {
  switch (status) {
    case "MASTERED":
      return { label: "已掌握", className: "bg-emerald-500/10 text-emerald-700 dark:text-emerald-400" };
    case "LEARNING":
      return { label: "练习中", className: "bg-primary/10 text-primary" };
    case "NOT_PRACTICED":
      return { label: "未练习", className: "bg-amber-500/10 text-amber-600 dark:text-amber-400" };
    default:
      return { label: "暂无测验题", className: "bg-muted/60 text-muted-foreground/60" };
  }
}

interface ChapterMasteryPanelProps {
  docId: number;
}

/**
 * 单文档章节掌握度面板
 *
 * 数据由服务端聚合（不在前端全量推导）。点击章节进入该文档学习页（step=1），
 * 不承诺直接开练到某一章——页面会提示在学习页中选择章节。
 */
export function ChapterMasteryPanel({ docId }: ChapterMasteryPanelProps) {
  const [data, setData] = useState<ChapterMasteryResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  const [reloadToken, setReloadToken] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(false);
    setData(null);
    request<ChapterMasteryResponse>(`/stats/documents/${docId}/chapters`)
      .then((d) => {
        if (!cancelled) setData(d);
      })
      .catch(() => {
        if (!cancelled) setError(true);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [docId, reloadToken]);

  if (loading) {
    return (
      <div className="flex items-center justify-center gap-2 py-6 text-xs text-muted-foreground">
        <Loader2 className="h-3.5 w-3.5 animate-spin" />
        正在计算章节掌握度…
      </div>
    );
  }

  if (error || !data) {
    return (
      <StateBlock
        variant="error"
        compact
        title="章节掌握度加载失败"
        onRetry={() => setReloadToken((t) => t + 1)}
      />
    );
  }

  const learnHref = `/?doc=${docId}&step=1`;
  const rows = flattenChapters(data.chapters);

  if (!data.hasOutline || rows.length === 0) {
    return (
      <div className="space-y-2 py-2 text-center">
        <StateBlock
          variant="empty"
          compact
          title="该文档还没有章节大纲，无法按章节统计"
        />
        <a href={learnHref} className="inline-block text-xs font-medium text-primary hover:underline">
          前往学习页
        </a>
      </div>
    );
  }

  const masteredCount = rows.filter((r) => r.node.status === "MASTERED").length;
  const chapterCount = rows.length;
  const unmapped = data.unmappedQuestions + data.unmappedCards;

  return (
    <div className="space-y-2.5">
      <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-xs text-muted-foreground/70">
        <span>
          已作答 <span className="font-medium text-foreground/80 tabular-nums">{data.answeredQuestions}</span>
          <span className="tabular-nums"> / {data.totalQuestions}</span> 题
        </span>
        <span>
          已掌握 <span className="font-medium text-foreground/80 tabular-nums">{masteredCount}</span>
          <span className="tabular-nums"> / {chapterCount}</span> 章
        </span>
      </div>

      <p className="text-[11px] text-muted-foreground/50">
        点击章节进入学习页，在页面中选择对应章节开始练习。
      </p>

      <div className="rounded-lg border border-border/50 bg-card divide-y divide-border/30">
        {rows.map(({ node, depth }, i) => {
          const meta = chapterStatusMeta(node.status);
          const pct = Math.max(0, Math.min(100, node.accuracy ?? 0));
          return (
            <a
              key={`${node.sectionId ?? "x"}-${i}`}
              href={learnHref}
              className="block py-2 pr-3 hover:bg-muted/40 transition-colors"
              style={{ paddingLeft: `${12 + depth * 14}px` }}
            >
              <div className="flex items-center gap-2 min-w-0">
                <span
                  className={cn(
                    "flex-1 min-w-0 truncate text-xs",
                    depth === 0 ? "font-medium text-foreground/80" : "text-foreground/70",
                  )}
                >
                  {node.title || "未命名章节"}
                </span>
                <span className={cn("shrink-0 rounded-full px-1.5 py-0.5 text-[11px] font-medium", meta.className)}>
                  {meta.label}
                </span>
              </div>
              <div className="mt-1.5 flex items-center gap-2.5">
                <div className="flex-1 min-w-0">
                  <div
                    className="h-1 rounded-full bg-muted/50 overflow-hidden"
                    role="meter"
                    aria-label={`${node.title}正确率`}
                    aria-valuemin={0}
                    aria-valuemax={100}
                    aria-valuenow={pct}
                    aria-valuetext={node.accuracy === null ? "尚未作答" : `${pct}%`}
                  >
                    <div
                      className={cn(
                        "h-full rounded-full transition-all duration-500",
                        pct >= 80 ? "bg-emerald-500" : pct >= 60 ? "bg-amber-500" : "bg-destructive",
                      )}
                      style={{ width: `${pct}%` }}
                    />
                  </div>
                </div>
                <span className="shrink-0 text-[11px] text-muted-foreground/60 tabular-nums">
                  {node.answered}/{node.questionCount} 题
                </span>
                <span className="shrink-0 w-12 text-right text-[11px] font-medium tabular-nums text-foreground/70">
                  {node.accuracy === null ? "—" : `${node.accuracy}%`}
                </span>
                {node.wrong > 0 && (
                  <span className="shrink-0 text-[11px] text-destructive/80 tabular-nums">错 {node.wrong}</span>
                )}
                {node.dueCards > 0 && (
                  <span className="shrink-0 text-[11px] text-amber-600 dark:text-amber-400 tabular-nums">
                    {node.dueCards} 张到期
                  </span>
                )}
              </div>
            </a>
          );
        })}
      </div>

      {unmapped > 0 && (
        <p className="text-[11px] text-muted-foreground/50">
          另有 {data.unmappedQuestions} 道题、{data.unmappedCards} 张卡片未标注章节，未计入以上统计。
        </p>
      )}
    </div>
  );
}
