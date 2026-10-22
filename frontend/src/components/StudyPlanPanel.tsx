"use client";

/**
 * 学习计划面板 — AI 生成 N 日学习计划, 按天分组展示, 任务可勾选完成
 *
 * 嵌入 StatsDashboard 个人中心看板, 自包含组件 (不依赖外部状态)
 */

import { useState, useEffect, useRef, useCallback } from "react";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { GenerationProgress } from "@/components/GenerationProgress";
import type { GenerationPhase } from "@/components/GenerationProgress";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { toast } from "sonner";
import {
  generateStudyPlan,
  getStudyPlan,
  updateStudyPlanItem,
  deleteStudyPlan,
  listDocuments,
  type StudyPlanResponse,
  type StudyPlanItem,
} from "@/lib/api";
import {
  CalendarRange,
  BookOpen,
  Layers,
  HelpCircle,
  PenLine,
  CheckCircle2,
  Circle,
  ChevronDown,
  MoreHorizontal,
  Trash2,
  RefreshCw,
  Loader2,
  Sparkles,
  Upload,
} from "lucide-react";

// ─── 生成阶段 ──────────────────────────────────────────────────────

const PLAN_GENERATION_PHASES: GenerationPhase[] = [
  { key: "analyze", label: "分析薄弱点", detail: "识别需要重点学习的知识点" },
  { key: "schedule", label: "编排每日任务", detail: "按优先级与时间分配学习内容" },
  { key: "spacing", label: "应用间隔效应", detail: "同一知识点的学-练-测间隔 1-2 天" },
  { key: "generate", label: "生成计划", detail: "整理输出学习计划" },
];

// ─── 活动类型映射 ──────────────────────────────────────────────────

const ACTIVITY_ICONS: Record<string, React.ComponentType<{ className?: string }>> = {
  READ_NOTE: BookOpen,
  REVIEW_CARDS: Layers,
  TAKE_QUIZ: HelpCircle,
  WRITE_ESSAY: PenLine,
};

// 每日时长选项
const MINUTE_OPTIONS = [30, 60, 90, 120];
// 天数选项
const DAY_OPTIONS = [3, 5, 7, 14];

// ─── 工具函数 ──────────────────────────────────────────────────────

/** 格式化日期为中文短格式 */
function fmtDate(dateStr: string): string {
  try {
    const d = new Date(dateStr);
    return `${d.getMonth() + 1}月${d.getDate()}日`;
  } catch {
    return dateStr;
  }
}

/** 计算计划中第 dayIndex 天对应的日期 */
function getDayDate(createdAt: string, dayIndex: number): Date {
  const d = new Date(createdAt);
  d.setDate(d.getDate() + (dayIndex - 1));
  return d;
}

/** 判断计划中某天是否为今天 */
function isToday(createdAt: string, dayIndex: number): boolean {
  const dayDate = getDayDate(createdAt, dayIndex);
  const now = new Date();
  return (
    dayDate.getFullYear() === now.getFullYear() &&
    dayDate.getMonth() === now.getMonth() &&
    dayDate.getDate() === now.getDate()
  );
}

// ─── 组件 ──────────────────────────────────────────────────────────

export function StudyPlanPanel({ onUpload }: { onUpload?: () => void }) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  // 数据状态
  const [loading, setLoading] = useState(true);
  const [plan, setPlan] = useState<StudyPlanResponse | null>(null);
  const [generating, setGenerating] = useState(false);
  const [generateStatus, setGenerateStatus] = useState<"running" | "error">("running");
  const [generateError, setGenerateError] = useState("");

  // 可用文档数（null = 未知/加载失败，不拦截生成；0 = 后端必然拒绝，前端直接防呆）
  // 与后端前置校验同口径：GET /documents 默认返回「已解析且未归档」的文档
  const [docCount, setDocCount] = useState<number | null>(null);

  // 生成参数
  const [dailyMinutes, setDailyMinutes] = useState(60);
  const [days, setDays] = useState(7);

  // UI: 已展开的 dayIndex 集合 — 今天默认展开
  const [expandedDays, setExpandedDays] = useState<Set<number>>(new Set());

  // 操作菜单状态
  const [menuOpen, setMenuOpen] = useState(false);

  // AbortController — React 18 double-mount 安全 (三元防护)
  const abortRef = useRef<AbortController | null>(null);
  const mountedRef = useRef(true);
  const prevCounterRef = useRef<number | undefined>(undefined);

  // mount/cleanup: cleanup 不 abort
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      prevCounterRef.current = undefined;
    };
  }, []);

  // ─── 拉取已有计划 ─────────────────────────────────────────────────

  const fetchPlan = useCallback(async () => {
    setLoading(true);
    try {
      const data = await getStudyPlan();
      if (!mountedRef.current) return;
      setPlan(data);
      // 今天对应的 dayIndex 默认展开
      if (data) {
        const todayIndex = data.items.find((item) =>
          isToday(data.createdAt, item.dayIndex),
        )?.dayIndex;
        if (todayIndex) setExpandedDays(new Set([todayIndex]));
      }
    } catch {
      // 无计划或网络异常 — 展示空态
    }
    setLoading(false);
  }, []);

  useEffect(() => {
    fetchPlan();
  }, [fetchPlan]);

  // ─── 拉取可用文档数（生成按钮防呆） ──────────────────────────────

  useEffect(() => {
    let cancelled = false;
    listDocuments()
      .then((docs) => {
        if (!cancelled && mountedRef.current) setDocCount(docs.length);
      })
      .catch(() => {
        // 拉取失败保持 null（未知），不拦截生成按钮，由后端兜底
      });
    return () => {
      cancelled = true;
    };
  }, []);

  // ─── 切换某天的展开/折叠 ──────────────────────────────────────────

  const toggleDayExpand = (dayIndex: number) => {
    setExpandedDays((prev) => {
      const next = new Set(prev);
      if (next.has(dayIndex)) next.delete(dayIndex);
      else next.add(dayIndex);
      return next;
    });
  };

  // ─── 勾选/取消任务 — 乐观更新 ─────────────────────────────────────

  const toggleItemStatus = useCallback(
    async (item: StudyPlanItem) => {
      const newStatus = item.status === "DONE" ? "PENDING" : "DONE";
      // 乐观更新
      setPlan((prev) => {
        if (!prev) return prev;
        return {
          ...prev,
          items: prev.items.map((i) =>
            i.id === item.id ? { ...i, status: newStatus } : i,
          ),
        };
      });
      try {
        await updateStudyPlanItem(item.id, newStatus);
      } catch (err) {
        // 失败回滚
        setPlan((prev) => {
          if (!prev) return prev;
          return {
            ...prev,
            items: prev.items.map((i) =>
              i.id === item.id ? { ...i, status: item.status } : i,
            ),
          };
        });
        toast.error((err as Error).message || "更新失败");
      }
    },
    [],
  );

  // ─── 生成计划 ─────────────────────────────────────────────────────

  const handleGenerate = async () => {
    const controller = new AbortController();
    abortRef.current = controller;
    setGenerating(true);
    setGenerateStatus("running");
    setGenerateError("");

    try {
      const result = await generateStudyPlan(
        { dailyMinutes, days },
        controller.signal,
      );
      if (!mountedRef.current || abortRef.current !== controller) return;
      setPlan(result);
      // 展开今天
      const todayIndex = result.items.find((item) =>
        isToday(result.createdAt, item.dayIndex),
      )?.dayIndex;
      if (todayIndex) setExpandedDays(new Set([todayIndex]));
      toast.success("学习计划已生成");
    } catch (err) {
      if (!mountedRef.current || abortRef.current !== controller) return;
      if ((err as Error).name !== "AbortError") {
        setGenerateStatus("error");
        const msg = (err as Error).message || "生成失败，请重试";
        setGenerateError(msg);
        toast.error(msg);
      }
    } finally {
      if (abortRef.current === controller) {
        abortRef.current = null;
        setGenerating(false);
      }
    }
  };

  /** 取消生成 */
  const cancelGenerate = () => {
    if (abortRef.current) {
      abortRef.current.abort();
      abortRef.current = null;
    }
    setGenerating(false);
    toast.info("已取消生成");
  };

  // ─── 重新生成 (需确认) ─────────────────────────────────────────────

  const handleRegenerate = async () => {
    setMenuOpen(false);
    if (
      !(await confirm({
        title: "重新生成学习计划",
        description: "当前计划将被替换，已完成的任务也会丢失。确定重新生成？",
        confirmLabel: "重新生成",
        destructive: false,
      }))
    )
      return;
    handleGenerate();
  };

  // ─── 删除计划 (需确认) ─────────────────────────────────────────────

  const handleDelete = async () => {
    setMenuOpen(false);
    if (
      !(await confirm({
        title: "删除学习计划",
        description: "确定删除当前学习计划？所有任务将被清除，且无法恢复。",
        confirmLabel: "删除",
        destructive: true,
      }))
    )
      return;
    try {
      await deleteStudyPlan();
      setPlan(null);
      setExpandedDays(new Set());
      toast.success("学习计划已删除");
    } catch (err) {
      toast.error((err as Error).message || "删除失败");
    }
  };

  // 关闭菜单（点击外部）
  useEffect(() => {
    if (!menuOpen) return;
    const handler = () => setMenuOpen(false);
    document.addEventListener("click", handler, { once: true });
    return () => document.removeEventListener("click", handler);
  }, [menuOpen]);

  // ─── 派生物 ────────────────────────────────────────────────────────

  // 按 dayIndex 分组
  const dayGroups = plan
    ? plan.items.reduce<Map<number, StudyPlanItem[]>>((map, item) => {
        const group = map.get(item.dayIndex) ?? [];
        group.push(item);
        map.set(item.dayIndex, group);
        return map;
      }, new Map())
    : new Map();

  const totalItems = plan?.items.length ?? 0;
  const doneItems = plan?.items.filter((i) => i.status === "DONE").length ?? 0;
  const avgDailyMin = plan ? Math.round(plan.dailyMinutes) : 0;

  // ─── 渲染: 加载中 ─────────────────────────────────────────────────

  if (loading) {
    return (
      <div className="flex items-center justify-center py-8">
        <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
      </div>
    );
  }

  // ─── 渲染: 生成中 ─────────────────────────────────────────────────

  if (generating) {
    return (
      <Card className="rounded-2xl border-border/60 shadow-sm">
        <CardContent className="p-0">
          <GenerationProgress
            phases={PLAN_GENERATION_PHASES}
            title="正在生成学习计划"
            status={generateStatus}
            onCancel={cancelGenerate}
            errorMessage={generateError}
          />
        </CardContent>
      </Card>
    );
  }

  // ─── 渲染: 无计划 (空态) ──────────────────────────────────────────

  if (!plan) {
    return (
      <Card className="rounded-2xl border-border/60 shadow-sm">
        <CardContent className="p-5 space-y-4">
          {/* 标题行 */}
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-primary/10 shrink-0">
              <CalendarRange className="h-4.5 w-4.5 text-primary" />
            </div>
            <div className="min-w-0">
              <p className="text-sm font-semibold text-foreground/85">学习计划</p>
              <p className="text-xs text-muted-foreground/50">
                AI 按薄弱点和到期复习编排每日任务
              </p>
            </div>
          </div>

          {/* 参数设置 */}
          <div className="flex items-center gap-3 flex-wrap">
            <label className="flex items-center gap-1.5 text-xs text-muted-foreground">
              每日时长
              <select
                value={dailyMinutes}
                onChange={(e) => setDailyMinutes(Number(e.target.value))}
                className="rounded-lg border border-border/60 bg-background px-2.5 py-1.5 text-xs outline-none focus:border-primary/50"
              >
                {MINUTE_OPTIONS.map((m) => (
                  <option key={m} value={m}>
                    {m} 分钟
                  </option>
                ))}
              </select>
            </label>
            <label className="flex items-center gap-1.5 text-xs text-muted-foreground">
              天数
              <select
                value={days}
                onChange={(e) => setDays(Number(e.target.value))}
                className="rounded-lg border border-border/60 bg-background px-2.5 py-1.5 text-xs outline-none focus:border-primary/50"
              >
                {DAY_OPTIONS.map((d) => (
                  <option key={d} value={d}>
                    {d} 天
                  </option>
                ))}
              </select>
            </label>
          </div>

          {/* 生成按钮 / 无文档防呆 */}
          {docCount === 0 ? (
            <div className="flex items-center justify-between gap-3 rounded-xl border border-dashed border-border/60 bg-muted/30 px-4 py-3">
              <p className="text-xs text-muted-foreground">
                请先上传并解析文档，才能生成学习计划
              </p>
              {onUpload && (
                <Button
                  variant="outline"
                  size="sm"
                  className="rounded-lg h-7 px-3 text-xs shrink-0"
                  onClick={onUpload}
                >
                  <Upload className="h-3 w-3 mr-1" />
                  去上传
                </Button>
              )}
            </div>
          ) : (
            <Button
              className="rounded-xl h-10 px-5 text-sm gap-1.5 w-full sm:w-auto"
              onClick={handleGenerate}
            >
              <Sparkles className="h-4 w-4" />
              生成学习计划
            </Button>
          )}
        </CardContent>
      </Card>
    );
  }

  // ─── 渲染: 有计划 ─────────────────────────────────────────────────

  return (
    <Card className="rounded-2xl border-border/60 shadow-sm">
      <CardContent className="p-5 space-y-4">
        {/* ── 顶部: 标题 + 摘要 + 操作 ── */}
        <div className="flex items-start gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-primary/10 shrink-0">
            <CalendarRange className="h-4.5 w-4.5 text-primary" />
          </div>
          <div className="flex-1 min-w-0">
            <p className="text-sm font-semibold text-foreground/85 truncate">
              {plan.title}
            </p>
            <p className="text-xs text-muted-foreground/50 mt-0.5">
              共 {dayGroups.size} 天 · 每天约 {avgDailyMin} 分钟 · 已完成{" "}
              {doneItems}/{totalItems}
            </p>
          </div>

          {/* 操作菜单 (⋯) */}
          <div className="relative shrink-0">
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                setMenuOpen((v) => !v);
              }}
              className="flex h-7 w-7 items-center justify-center rounded-lg text-muted-foreground/50 hover:text-muted-foreground hover:bg-muted/50 transition-colors"
            >
              <MoreHorizontal className="h-4 w-4" />
            </button>
            {menuOpen && (
              <div
                className="absolute right-0 top-8 z-50 w-36 rounded-xl border border-border/60 bg-popover shadow-lg py-1"
                onClick={(e) => e.stopPropagation()}
              >
                <button
                  type="button"
                  onClick={handleRegenerate}
                  className="w-full flex items-center gap-2 px-3 py-2 text-xs text-foreground/70 hover:bg-muted/50 transition-colors"
                >
                  <RefreshCw className="h-3.5 w-3.5" />
                  重新生成
                </button>
                <button
                  type="button"
                  onClick={handleDelete}
                  className="w-full flex items-center gap-2 px-3 py-2 text-xs text-destructive hover:bg-destructive/5 transition-colors"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                  删除计划
                </button>
              </div>
            )}
          </div>
        </div>

        {/* ── 按天分组 ── */}
        <div className="space-y-2">
          {Array.from(dayGroups.entries()).map(([dayIndex, items]) => {
            const today = isToday(plan.createdAt, dayIndex);
            const expanded = expandedDays.has(dayIndex);
            const dayDone = items.filter((i: StudyPlanItem) => i.status === "DONE").length;
            const totalDayMin = items.reduce((s: number, i: StudyPlanItem) => s + i.estimatedMinutes, 0);
            const dayDate = getDayDate(plan.createdAt, dayIndex);

            return (
              <div
                key={dayIndex}
                className={cn(
                  "rounded-xl border transition-colors",
                  today
                    ? "border-primary/30 bg-primary/[0.03]"
                    : "border-border/40",
                )}
              >
                {/* 日标题行 */}
                <button
                  type="button"
                  onClick={() => toggleDayExpand(dayIndex)}
                  className="w-full flex items-center gap-3 px-4 py-3 text-left hover:bg-muted/30 transition-colors rounded-xl"
                >
                  <ChevronDown
                    className={cn(
                      "h-4 w-4 text-muted-foreground/50 shrink-0 transition-transform duration-200",
                      expanded && "rotate-180",
                    )}
                  />
                  <div className="flex-1 min-w-0 flex items-center gap-2 flex-wrap">
                    <span
                      className={cn(
                        "text-sm font-medium",
                        today
                          ? "text-primary"
                          : "text-foreground/75",
                      )}
                    >
                      第 {dayIndex} 天
                    </span>
                    <span className="text-[11px] text-muted-foreground/50">
                      {fmtDate(dayDate.toISOString())}
                      {today ? " · 今天" : ""}
                    </span>
                    {dayDate < new Date() && !today && (
                      <span className="text-[11px] text-muted-foreground/30">
                        (已过)
                      </span>
                    )}
                  </div>
                  <div className="flex items-center gap-3 shrink-0">
                    <span className="text-xs text-muted-foreground/60 tabular-nums">
                      {dayDone}/{items.length}
                    </span>
                    <span className="text-[11px] text-muted-foreground/40 tabular-nums w-12 text-right">
                      {totalDayMin} 分钟
                    </span>
                  </div>
                </button>

                {/* 任务列表 (展开时) */}
                {expanded && (
                  <div className="px-4 pb-3 pt-0.5 space-y-1.5">
                    {items
                      .sort((a: StudyPlanItem, b: StudyPlanItem) => a.sortOrder - b.sortOrder)
                      .map((item: StudyPlanItem) => {
                        const Icon =
                          ACTIVITY_ICONS[item.activityType] ?? BookOpen;
                        const isDone = item.status === "DONE";
                        return (
                          <div
                            key={item.id}
                            className={cn(
                              "flex items-center gap-3 rounded-lg px-3 py-2 transition-colors",
                              "hover:bg-muted/30",
                            )}
                          >
                            {/* 勾选按钮 */}
                            <button
                              type="button"
                              onClick={() => toggleItemStatus(item)}
                              className="shrink-0"
                              aria-label={isDone ? "标记未完成" : "标记完成"}
                            >
                              {isDone ? (
                                <CheckCircle2 className="h-5 w-5 text-emerald-500" />
                              ) : (
                                <Circle className="h-5 w-5 text-muted-foreground/30 hover:text-primary/60 transition-colors" />
                              )}
                            </button>

                            {/* 活动图标 */}
                            <div className="shrink-0 flex h-7 w-7 items-center justify-center rounded-lg bg-muted/40">
                              <Icon className="h-3.5 w-3.5 text-muted-foreground/50" />
                            </div>

                            {/* 标题 */}
                            <span
                              className={cn(
                                "flex-1 min-w-0 text-xs leading-relaxed",
                                isDone
                                  ? "text-muted-foreground/50 line-through"
                                  : "text-foreground/75",
                              )}
                            >
                              {item.title}
                            </span>

                            {/* 预计分钟 */}
                            <span className="shrink-0 text-[11px] text-muted-foreground/40 tabular-nums w-10 text-right">
                              {item.estimatedMinutes}分
                            </span>
                          </div>
                        );
                      })}
                  </div>
                )}
              </div>
            );
          })}
        </div>

        {/* ── 底部进度条 ── */}
        <div className="pt-2 border-t border-border/30">
          <div className="flex items-center justify-between mb-1.5">
            <span className="text-[11px] text-muted-foreground/50">
              整体进度
            </span>
            <span className="text-[11px] text-muted-foreground/60 tabular-nums">
              {doneItems}/{totalItems}
            </span>
          </div>
          <div className="h-1.5 rounded-full bg-muted/40 overflow-hidden">
            <div
              className={cn(
                "h-full rounded-full transition-all duration-500",
                doneItems === totalItems
                  ? "bg-emerald-500"
                  : doneItems / totalItems >= 0.5
                    ? "bg-primary"
                    : "bg-amber-500",
              )}
              style={{
                width: `${totalItems > 0 ? Math.round((doneItems * 100) / totalItems) : 0}%`,
              }}
            />
          </div>
        </div>
      </CardContent>
      {confirmDialog}
    </Card>
  );
}
