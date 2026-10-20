"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { Button } from "@/components/ui/button";
import { getTrackLabel } from "@/components/ExamModeToggle";
import {
  CheckCircle2,
  Loader2,
  Play,
  Presentation,
  RotateCcw,
  Sparkles,
  X,
  XCircle,
} from "lucide-react";
import { toast } from "sonner";
import { getDocumentOutline, getQuotaMe, type DocumentOutline, type OutlineSection, type QuotaMe } from "@/lib/api";
import {
  createLectureDraft,
  getLectureDetail,
  getLectureQuota,
  regenerateLectureScene,
  streamLectureGeneration,
  type LectureDetail,
  type LectureQuota,
  type LectureScene,
  type LectureTone,
} from "@/lib/lecture";
import { LectureTemplateStage } from "./LectureTemplateStage";
import { getSceneFinalStep } from "@/lib/lectureVisual";
import { LecturePlayer } from "./LecturePlayer";
import { useModalAccessibility } from "@/hooks/useModalAccessibility";

interface LectureGenerateModalProps {
  docId: number;
  title?: string;
  sectionContext?: string;
  startChunk?: number;
  endChunk?: number;
  sectionIds?: string[];
  initialTone?: LectureTone;
  examTrack?: string;
  onClose: () => void;
  onOpen: (lectureId: number) => void;
}

type Phase = "form" | "drafting" | "review" | "generating" | "done" | "error";
type SceneState = "PENDING" | "RUNNING" | "OK" | "FAILED";

const ROLE_LABEL: Record<string, string> = {
  hook: "开场",
  concept: "概念",
  mechanism: "机制",
  example: "示例",
  pitfall: "易错",
  recap: "小结",
};

function flattenRangeSections(
  nodes: OutlineSection[],
  depth = 0,
): { section: OutlineSection; depth: number }[] {
  const result: { section: OutlineSection; depth: number }[] = [];
  for (const node of nodes) {
    const children = node.children ?? [];
    const hasRangeChild = children.some(
      (child) => child.startChunk != null && child.endChunk != null,
    );
    if (node.startChunk != null && node.endChunk != null && !hasRangeChild) {
      result.push({ section: node, depth });
    }
    result.push(...flattenRangeSections(children, depth + 1));
  }
  return result;
}

function collectRangeSectionIds(nodes: OutlineSection[]): string[] {
  return flattenRangeSections(nodes).map(({ section }) => section.id);
}

export function LectureGenerateModal({
  docId,
  title,
  sectionContext,
  startChunk,
  endChunk,
  sectionIds,
  initialTone,
  examTrack,
  onClose,
  onOpen,
}: LectureGenerateModalProps) {
  const [phase, setPhase] = useState<Phase>("form");
  const [targetMinutes, setTargetMinutes] = useState(10);
  const [tone, setTone] = useState<LectureTone>(initialTone ?? "UNDERSTAND");
  const [scopeText, setScopeText] = useState(sectionContext ?? "");
  const [rangeMode, setRangeMode] = useState<"all" | "sections" | "custom">("sections");
  const [outline, setOutline] = useState<DocumentOutline | null>(null);
  const [outlineLoading, setOutlineLoading] = useState(false);
  const [selectedSectionIds, setSelectedSectionIds] = useState<Set<string>>(new Set());
  const [startChunkInput, setStartChunkInput] = useState(startChunk ? String(startChunk) : "");
  const [endChunkInput, setEndChunkInput] = useState(endChunk ? String(endChunk) : "");
  const [detail, setDetail] = useState<LectureDetail | null>(null);
  const [sceneState, setSceneState] = useState<Record<number, SceneState>>({});
  const [sceneCache, setSceneCache] = useState<Record<number, LectureScene>>({});
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [quota, setQuota] = useState<LectureQuota | null>(null);
  const [quotaMe, setQuotaMe] = useState<QuotaMe | null>(null);
  const router = useRouter();
  const [previewLectureId, setPreviewLectureId] = useState<number | null>(null);
  const [retrying, setRetrying] = useState(false);
  const abortRef = useRef<AbortController | null>(null);
  const modalRef = useRef<HTMLDivElement>(null);
  const elapsedRef = useRef(Date.now());
  const [elapsedSec, setElapsedSec] = useState(0);

  const sceneCount = detail?.outline.length ?? 0;
  const okCount = Object.values(sceneState).filter((s) => s === "OK").length;
  const failCount = Object.values(sceneState).filter((s) => s === "FAILED").length;
  const progress = sceneCount ? ((okCount + failCount) / sceneCount) * 100 : 0;
  const previewScene = useMemo(() => {
    const keys = Object.keys(sceneCache);
    if (keys.length === 0) return null;
    return sceneCache[Number(keys[keys.length - 1])] ?? null;
  }, [sceneCache]);

  const rangeSections = useMemo(
    () => (outline ? flattenRangeSections(outline.outline.sections) : []),
    [outline],
  );
  const selectedRangeSections = rangeSections.filter(({ section }) =>
    selectedSectionIds.has(section.id),
  );
  const selectedRange = useMemo(() => {
    if (rangeMode === "all") {
      return { start: undefined as number | undefined, end: undefined as number | undefined, label: "整本文档" };
    }
    if (rangeMode === "custom") {
      return {
        start: startChunkInput ? Number(startChunkInput) : undefined,
        end: endChunkInput ? Number(endChunkInput) : undefined,
        label: "",
      };
    }
    const starts = selectedRangeSections.map(({ section }) => section.startChunk ?? 0);
    const ends = selectedRangeSections.map(({ section }) => section.endChunk ?? 0);
    return {
      start: starts.length ? Math.min(...starts) : undefined,
      end: ends.length ? Math.max(...ends) : undefined,
      label: selectedRangeSections.map(({ section }) => section.title).join("、"),
    };
  }, [rangeMode, selectedRangeSections, startChunkInput, endChunkInput]);

  useEffect(() => {
    let cancelled = false;
    setOutlineLoading(true);
    getDocumentOutline(docId)
      .then((data) => {
        if (cancelled) return;
        setOutline(data);
        setSelectedSectionIds(new Set(collectRangeSectionIds(data.outline.sections)));
        setRangeMode("sections");
      })
      .catch(() => {
        if (!cancelled) setOutline(null);
      })
      .finally(() => {
        if (!cancelled) setOutlineLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [docId, startChunk, endChunk]);

  useEffect(() => {
    if (!outline || !sectionIds || sectionIds.length === 0) return;
    const allRangeIds = collectRangeSectionIds(outline.outline.sections);
    const next = new Set(sectionIds.filter((id) => allRangeIds.includes(id)));
    if (next.size > 0) {
      setSelectedSectionIds(next);
      setRangeMode("sections");
    }
  }, [outline, sectionIds]);

  useEffect(() => {
    let cancelled = false;
    getLectureQuota()
      .then((data) => {
        if (!cancelled) setQuota(data);
      })
      .catch(() => {});
    // 能力墙：讲解文稿属于 Pro 能力，Free 用户应在按钮上直接看到锁定态，
    // 而不是点了才收到 402（能力墙要前置可见，否则等于没有）
    getQuotaMe()
      .then((data) => {
        if (!cancelled) setQuotaMe(data);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, []);

  /** 讲解文稿是否被能力墙锁住（Free 档） */
  const lectureLocked = quotaMe
    ? !quotaMe.unlimited && !quotaMe.features.includes("lecture")
    : false;

  /**
   * 需要升级/换额度时，按钮不能只是置灰——文案写着「升级 Pro 解锁」却点不动，
   * 是把用户引到一个走不出去的死胡同。锁定态一律改成可点击并跳定价页。
   */
  const needUpgrade = lectureLocked || quota?.remaining === 0;

  const toggleRangeSection = useCallback((id: string) => {
    setSelectedSectionIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }, []);

  const selectAllRangeSections = useCallback(() => {
    setSelectedSectionIds(new Set(rangeSections.map(({ section }) => section.id)));
  }, [rangeSections]);

  const clearRangeSections = useCallback(() => {
    setSelectedSectionIds(new Set());
  }, []);

  const handleDraft = useCallback(async () => {
    if (rangeMode === "sections" && selectedRangeSections.length === 0) {
      toast.error("请至少选择一个章节");
      return;
    }
    setPhase("drafting");
    setErrorMsg(null);
    try {
      const sectionIds =
        rangeMode === "custom"
          ? undefined
          : selectedRangeSections.map(({ section }) => section.id);
      const rangeLabel = rangeMode === "custom" ? undefined : selectedRange.label;
      const context =
        scopeText.trim() || (rangeMode === "custom" ? undefined : selectedRange.label) || undefined;
      const data = await createLectureDraft({
        docId,
        title: title?.trim() || undefined,
        sectionIds,
        rangeLabel,
        sectionContext: context,
        startChunk: selectedRange.start,
        endChunk: selectedRange.end,
        targetMinutes,
        tone,
        examTrack,
      });
      setDetail(data);
      const initial: Record<number, SceneState> = {};
      for (const item of data.outline) initial[item.no] = "PENDING";
      setSceneState(initial);
      setSceneCache({});
      setPhase("review");
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : "生成讲解路线失败");
      setPhase("error");
    }
  }, [
    docId,
    title,
    scopeText,
    rangeMode,
    selectedRange,
    selectedRangeSections,
    targetMinutes,
    tone,
    examTrack,
  ]);

  const handleStart = useCallback(() => {
    if (!detail) return;
    setPhase("generating");
    setSceneState(() => {
      const next: Record<number, SceneState> = {};
      for (const item of detail.outline) next[item.no] = "RUNNING";
      return next;
    });
    setSceneCache({});
    elapsedRef.current = Date.now();
    const abort = streamLectureGeneration(detail.id, {
      onScene: (evt) => {
        setSceneState((prev) => ({ ...prev, [evt.no]: evt.status === "FAILED" ? "FAILED" : "OK" }));
        if (evt.scene) {
          setSceneCache((prev) => ({ ...prev, [evt.no]: evt.scene! }));
        }
      },
      onDone: async (result) => {
        try {
          const latest = await getLectureDetail(result.lectureId);
          setDetail(latest);
        } catch {
          // 详情刷新失败时保留流式事件状态。
        }
        setPhase("done");
      },
      onError: (message) => {
        setErrorMsg(message);
        setPhase("error");
      },
    });
    abortRef.current = abort;
  }, [detail]);

  useEffect(() => {
    if (phase !== "generating") return;
    const timer = setInterval(() => {
      setElapsedSec(Math.floor((Date.now() - elapsedRef.current) / 1000));
    }, 1000);
    return () => clearInterval(timer);
  }, [phase]);

  useEffect(() => {
    if (phase !== "generating" || !detail?.id) return;
    let cancelled = false;
    const timer = setInterval(async () => {
      try {
        const latest = await getLectureDetail(detail.id!);
        if (cancelled) return;
        setDetail(latest);
        for (const scene of latest.scenes) {
          setSceneState((prev) => ({
            ...prev,
            [scene.sceneNo]: scene.status === "FAILED" ? "FAILED" : "OK",
          }));
          if (scene.status === "COMPLETE") {
            setSceneCache((prev) => ({ ...prev, [scene.sceneNo]: scene }));
          }
        }
        if (latest.status !== "GENERATING") {
          abortRef.current?.abort();
          setPhase("done");
        }
      } catch {
        // 单次轮询失败不打断生成，等待下一次轮询。
      }
    }, 2000);
    return () => {
      cancelled = true;
      clearInterval(timer);
    };
  }, [phase, detail?.id]);

  const cancel = useCallback(() => {
    abortRef.current?.abort();
    onClose();
  }, [onClose]);

  useModalAccessibility(modalRef, cancel);

  const retryFailed = useCallback(async () => {
    if (!detail) return;
    setRetrying(true);
    try {
      for (const no of Object.keys(sceneState)) {
        if (sceneState[Number(no)] !== "FAILED") continue;
        setSceneState((prev) => ({ ...prev, [Number(no)]: "RUNNING" }));
        const updated = await regenerateLectureScene(detail.id, Number(no));
        setDetail(updated);
        const latest = updated.scenes.find((s) => s.sceneNo === Number(no));
        if (latest) {
          setSceneState((prev) => ({ ...prev, [Number(no)]: "OK" }));
          setSceneCache((prev) => ({ ...prev, [Number(no)]: latest }));
        }
      }
      toast.success("失败场景已重试");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "重试失败");
    } finally {
      setRetrying(false);
    }
  }, [detail, sceneState]);

  const openPlayer = useCallback(() => {
    if (!detail) return;
    onOpen(detail.id);
  }, [detail, onOpen]);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-0 backdrop-blur-[2px] md:p-4" role="dialog" aria-modal="true">
      <div
        ref={modalRef}
        tabIndex={-1}
        className="flex h-full w-full max-w-4xl flex-col overflow-hidden rounded-none border-0 bg-background shadow-lg outline-none animate-card-enter md:h-[88vh] md:rounded-2xl md:border md:border-border/40"
      >
        <div className="flex shrink-0 items-center justify-between border-b border-border/40 px-4 py-3">
          <div className="flex items-center gap-2">
            <Presentation className="h-4 w-4 text-primary" />
            <h3 className="font-brand-heading text-base font-semibold">生成讲解文稿</h3>
          </div>
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={cancel} aria-label="关闭">
            <X className="h-4 w-4" />
          </Button>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto p-4 md:p-5">
          {phase === "form" && (
            <div className="mx-auto grid w-full max-w-3xl gap-5 lg:grid-cols-[280px_minmax(0,1fr)]">
              <aside className="self-start rounded-xl border border-border/40 bg-card/60 p-4 lg:sticky lg:top-0">
                <div className="flex items-center gap-2">
                  <Presentation className="h-4 w-4 text-primary" />
                  <p className="font-brand-heading text-sm font-semibold">备课摘要</p>
                </div>
                <p className="mt-1 truncate text-xs text-muted-foreground">{title ?? "当前文档"}</p>
                <dl className="mt-4 space-y-2.5 text-sm">
                  <div className="flex items-center justify-between gap-3">
                    <dt className="text-xs text-muted-foreground">讲解风格</dt>
                    <dd className="font-medium tabular-nums">{tone === "UNDERSTAND" ? "理解" : "应试"}</dd>
                  </div>
                  <div className="flex items-center justify-between gap-3">
                    <dt className="text-xs text-muted-foreground">目标时长</dt>
                    <dd className="font-medium tabular-nums">{targetMinutes} 分钟</dd>
                  </div>
                  <div className="flex items-center justify-between gap-3">
                    <dt className="text-xs text-muted-foreground">范围</dt>
                    <dd className="max-w-[150px] truncate text-right font-medium">
                      {rangeMode === "all"
                        ? "整本文档"
                        : rangeMode === "sections"
                          ? `按章节 · ${selectedRangeSections.length} 章`
                          : "自定义片段"}
                    </dd>
                  </div>
                  <div className="flex items-center justify-between gap-3">
                    <dt className="text-xs text-muted-foreground">覆盖片段</dt>
                    <dd className="font-medium tabular-nums">
                      {selectedRange.start != null && selectedRange.end != null
                        ? `${selectedRange.start}-${selectedRange.end}`
                        : "AI 按范围生成"}
                    </dd>
                  </div>
                </dl>
                <div className="mt-4 border-t border-border/40 pt-3 text-[11px] text-muted-foreground">
                  {quota ? `今日剩余 ${quota.remaining} 额度` : "正在读取今日额度..."}
                </div>
              </aside>

              <div className="min-w-0 space-y-5">
              <div>
                <p className="text-sm font-semibold">目标时长</p>
                <div className="mt-2 grid grid-cols-4 gap-2">
                  {[5, 10, 15, 20].map((minutes) => (
                    <button
                      key={minutes}
                      type="button"
                      onClick={() => setTargetMinutes(minutes)}
                      className={`rounded-lg border px-3 py-2.5 text-sm font-medium transition-[transform,border-color,background-color,color] duration-150 active:scale-[0.98] max-md:min-h-11 ${
                        targetMinutes === minutes
                          ? "border-primary/40 bg-primary/10 text-primary"
                          : "border-border/50 text-muted-foreground hover:bg-muted"
                      }`}
                    >
                      {minutes} 分钟
                    </button>
                  ))}
                </div>
                {examTrack && tone === "EXAM" && (
                  <p className="mt-1.5 text-xs text-muted-foreground">
                    当前文档赛道：{getTrackLabel(examTrack)}
                  </p>
                )}
              </div>

              <div>
                <p className="text-sm font-semibold">讲解风格</p>
                <div className="mt-2 grid grid-cols-2 gap-2">
                  {[
                    { value: "UNDERSTAND" as const, label: "理解" },
                    { value: "EXAM" as const, label: "应试" },
                  ].map((item) => (
                    <button
                      key={item.value}
                      type="button"
                      onClick={() => setTone(item.value)}
                      className={`rounded-lg border px-3 py-2.5 text-sm font-medium transition-[transform,border-color,background-color,color] duration-150 active:scale-[0.98] max-md:min-h-11 ${
                        tone === item.value
                          ? "border-primary/40 bg-primary/10 text-primary"
                          : "border-border/50 text-muted-foreground hover:bg-muted"
                      }`}
                    >
                      {item.label}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <p className="text-sm font-semibold">选择范围</p>
                {outlineLoading ? (
                  <div className="mt-2 flex items-center gap-2 rounded-xl border border-border/40 bg-muted/20 px-3 py-4 text-xs text-muted-foreground">
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    正在读取文档大纲...
                  </div>
                ) : outline ? (
                  <>
                    <div className="mt-2 grid grid-cols-3 gap-2">
                      {[
                        { value: "all" as const, label: "整本文档" },
                        { value: "sections" as const, label: "按章节勾选" },
                        { value: "custom" as const, label: "自定义片段" },
                      ].map((item) => (
                        <button
                          key={item.value}
                          type="button"
                          onClick={() => setRangeMode(item.value)}
                          className={`rounded-lg border px-3 py-2 text-xs font-medium transition-[transform,border-color,background-color,color] duration-150 active:scale-[0.98] max-md:min-h-11 ${
                            rangeMode === item.value
                              ? "border-primary/40 bg-primary/10 text-primary"
                              : "border-border/50 text-muted-foreground hover:bg-muted"
                          }`}
                        >
                          {item.label}
                        </button>
                      ))}
                    </div>

                    {rangeMode === "all" && (
                      <p className="mt-3 rounded-xl border border-border/40 bg-muted/20 px-3 py-2.5 text-xs text-muted-foreground">
                        按整本文档生成讲解文稿。
                      </p>
                    )}

                    {rangeMode === "sections" && (
                      <div className="mt-3 overflow-hidden rounded-xl border border-border/40">
                        <div className="flex items-center justify-between border-b border-border/40 bg-muted/20 px-3 py-2">
                          <span className="text-xs text-muted-foreground">
                            已选 {selectedRangeSections.length} 章
                          </span>
                          <div className="flex gap-2 text-[11px]">
                            <button type="button" onClick={selectAllRangeSections} className="max-md:min-h-11 max-md:px-2 text-primary transition-[color,scale] duration-150 hover:underline active:scale-[0.98]">
                              全选
                            </button>
                            <button type="button" onClick={clearRangeSections} className="max-md:min-h-11 max-md:px-2 text-muted-foreground transition-[color,scale] duration-150 hover:underline active:scale-[0.98]">
                              清空
                            </button>
                          </div>
                        </div>
                        <div className="max-h-56 space-y-0.5 overflow-y-auto p-1.5">
                          {rangeSections.map(({ section, depth }) => (
                            <label
                              key={section.id}
                              style={{ paddingLeft: `${8 + depth * 18}px` }}
                              className="flex cursor-pointer items-center gap-2 rounded-lg px-2 py-1.5 transition-[transform,background-color] duration-150 hover:bg-muted/60 active:scale-[0.99] max-md:min-h-11"
                            >
                              <input
                                type="checkbox"
                                checked={selectedSectionIds.has(section.id)}
                                onChange={() => toggleRangeSection(section.id)}
                                className="h-4 w-4 rounded border-border accent-primary focus:ring-primary/20"
                              />
                              <span className="min-w-0 flex-1 truncate text-xs">{section.title}</span>
                              <span className="shrink-0 text-[10px] tabular-nums text-muted-foreground/60">
                                {section.startChunk}–{section.endChunk}
                              </span>
                            </label>
                          ))}
                        </div>
                        <div className="border-t border-border/40 bg-muted/20 px-3 py-2 text-[11px] text-muted-foreground">
                          {selectedRange.start != null && selectedRange.end != null
                            ? `覆盖片段 ${selectedRange.start}-${selectedRange.end}`
                            : "请至少选择一个章节"}
                        </div>
                      </div>
                    )}

                    {rangeMode === "custom" && (
                      <div className="mt-3 grid grid-cols-2 gap-3">
                        <label className="block">
                          <span className="text-sm font-semibold">起始片段</span>
                          <input
                            type="number"
                            min={1}
                            value={startChunkInput}
                            onChange={(e) => setStartChunkInput(e.target.value)}
                            placeholder="可选"
                            className="mt-2 w-full rounded-xl border border-border/50 bg-muted/30 px-3 py-2.5 text-sm outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
                          />
                        </label>
                        <label className="block">
                          <span className="text-sm font-semibold">结束片段</span>
                          <input
                            type="number"
                            min={1}
                            value={endChunkInput}
                            onChange={(e) => setEndChunkInput(e.target.value)}
                            placeholder="可选"
                            className="mt-2 w-full rounded-xl border border-border/50 bg-muted/30 px-3 py-2.5 text-sm outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
                          />
                        </label>
                      </div>
                    )}
                  </>
                ) : (
                  <>
                    <p className="mt-2 text-xs text-muted-foreground">
                      当前文档没有可用大纲，可使用片段范围手动选择。
                    </p>
                    <div className="mt-3 grid grid-cols-2 gap-3">
                      <label className="block">
                        <span className="text-sm font-semibold">起始片段</span>
                        <input
                          type="number"
                          min={1}
                          value={startChunkInput}
                          onChange={(e) => setStartChunkInput(e.target.value)}
                          placeholder="可选"
                          className="mt-2 w-full rounded-xl border border-border/50 bg-muted/30 px-3 py-2.5 text-sm outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
                        />
                      </label>
                      <label className="block">
                        <span className="text-sm font-semibold">结束片段</span>
                        <input
                          type="number"
                          min={1}
                          value={endChunkInput}
                          onChange={(e) => setEndChunkInput(e.target.value)}
                          placeholder="可选"
                          className="mt-2 w-full rounded-xl border border-border/50 bg-muted/30 px-3 py-2.5 text-sm outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
                        />
                      </label>
                    </div>
                  </>
                )}
              </div>

              <div>
                <label className="text-sm font-semibold" htmlFor="lecture-scope">补充说明（可选）</label>
                <textarea
                  id="lecture-scope"
                  value={scopeText}
                  onChange={(e) => setScopeText(e.target.value)}
                  rows={2}
                  placeholder="例如：重点讲清病机演变过程；不填则按所选章节自动生成"
                  className="mt-2 w-full resize-y rounded-xl border border-border/50 bg-muted/30 px-3 py-2.5 text-sm leading-relaxed outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
                />
              </div>

              {lectureLocked ? (
                <p className="rounded-lg border border-amber-500/25 bg-amber-500/10 px-3 py-2 text-center text-[11px] leading-relaxed text-amber-700 dark:text-amber-400">
                  讲解文稿是 Pro 功能 · 免费版仍可用刷题、闪卡与导师答疑
                </p>
              ) : quotaMe?.unlimited ? (
                <p className="text-center text-[11px] text-muted-foreground">
                  管理员账号 · 不限额
                </p>
              ) : quota && quota.remaining === 0 ? (
                <p className="rounded-lg border border-amber-500/25 bg-amber-500/10 px-3 py-2 text-center text-[11px] leading-relaxed text-amber-700 dark:text-amber-400">
                  今日额度已用完 · 明天 0 点重置，升级 Pro 可获得 200/天
                </p>
              ) : quota && (
                <p className="text-center text-[11px] text-muted-foreground">
                  今日剩余 {quota.remaining} 额度 · 本次消耗约 40
                </p>
              )}
              <Button
                className="w-full max-md:h-11"
                variant={needUpgrade ? "outline" : "default"}
                onClick={needUpgrade ? () => router.push("/pricing") : handleDraft}
              >
                <Sparkles className="mr-1.5 h-4 w-4" />
                {lectureLocked
                  ? "升级 Pro 解锁讲解"
                  : quota?.remaining === 0
                    ? "查看套餐与额度"
                    : "生成讲解路线"}
              </Button>
              </div>
            </div>
          )}

          {phase === "drafting" && (
            <div className="flex h-full min-h-56 flex-col items-center justify-center gap-3 text-center">
              <Loader2 className="h-7 w-7 animate-spin text-primary" />
              <p className="text-sm text-muted-foreground">正在设计讲解路线...</p>
            </div>
          )}

          {phase === "review" && detail && (
            <div className="mx-auto max-w-2xl space-y-4">
              <div className="flex items-center justify-between gap-3">
                <div>
                  <p className="font-brand-heading text-base font-semibold">{detail.title}</p>
                  <p className="text-xs text-muted-foreground">
                    {detail.outline.length} 个场景 · 目标 {detail.targetMinutes} 分钟
                  </p>
                </div>
                <Button className="max-md:h-11" onClick={handleStart}>
                  <Play className="mr-1.5 h-4 w-4" />
                  确认并生成正文
                </Button>
              </div>
              <div className="space-y-2">
                {detail.outline.map((item) => (
                  <div key={item.no} className="flex items-start gap-3 rounded-xl border border-border/40 bg-card/50 p-3">
                    <span className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-xs font-bold text-primary">
                      {item.no}
                    </span>
                    <div className="min-w-0 flex-1">
                      <div className="flex items-center gap-2">
                        <p className="truncate text-sm font-semibold">{item.title}</p>
                        <span className="shrink-0 rounded-md bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground">
                          {ROLE_LABEL[item.role] ?? item.role}
                        </span>
                        <span className="shrink-0 text-[11px] text-muted-foreground tabular-nums">
                          ~{Math.round(item.durationSec / 10) * 10}s
                        </span>
                      </div>
                      <p className="mt-1 text-xs leading-relaxed text-muted-foreground">{item.keyPoint}</p>
                    </div>
                  </div>
                ))}
              </div>
            </div>
          )}

          {phase === "generating" && detail && (
            <div className="grid min-h-full gap-4 lg:grid-cols-[300px_1fr]">
              <div className="space-y-3">
                <div className="rounded-xl border border-border/40 bg-card/50 p-3">
                  <div className="flex items-center justify-between text-xs text-muted-foreground">
                    <span>生成进度</span>
                    <span className="tabular-nums">{okCount + failCount} / {sceneCount}</span>
                  </div>
                  <div className="mt-2 h-1.5 overflow-hidden rounded-full bg-muted" role="progressbar" aria-valuemin={0} aria-valuemax={sceneCount} aria-valuenow={okCount + failCount}>
                    <div
                      className="h-full w-full rounded-full bg-primary transition-transform duration-300 ease-out"
                      style={{ transform: `scaleX(${progress / 100})`, transformOrigin: "left" }}
                    />
                  </div>
                  <p className="mt-2 text-[11px] text-muted-foreground">已等待 {elapsedSec}s，已完成场景会立即出现在右侧</p>
                </div>
                <div className="space-y-2">
                  {detail.outline.map((item) => {
                    const state = sceneState[item.no] ?? "PENDING";
                    return (
                      <div key={item.no} className="flex items-center gap-2.5 rounded-xl border border-border/40 bg-card/50 px-3 py-2">
                        <span className="w-6 shrink-0 text-center text-sm font-semibold tabular-nums text-primary">{item.no}</span>
                        <span className="min-w-0 flex-1 truncate text-sm">{item.title}</span>
                        {state === "RUNNING" && <Loader2 className="h-4 w-4 shrink-0 animate-spin text-primary" />}
                        {state === "OK" && <CheckCircle2 className="h-4 w-4 shrink-0 text-lime-600" />}
                        {state === "FAILED" && <XCircle className="h-4 w-4 shrink-0 text-destructive" />}
                        {state === "PENDING" && <span className="h-4 w-4 shrink-0 rounded-full border border-muted-foreground/20" aria-label="等待生成" />}
                      </div>
                    );
                  })}
                </div>
              </div>
              <div className="min-h-72 rounded-xl border border-border/40 bg-muted/20 p-3">
                {previewScene ? (
                  <>
                    <div className="mb-2 flex items-center justify-between">
                      <p className="text-xs font-medium text-muted-foreground">实时预览：第 {previewScene.sceneNo} 个场景</p>
                      <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => setPreviewLectureId(detail.id)} aria-label="打开播放器">
                        <Play className="h-4 w-4" />
                      </Button>
                    </div>
                    <div className="relative aspect-video overflow-hidden rounded-lg border border-border/40 bg-background">
                      <LectureTemplateStage scene={previewScene} visualStep={getSceneFinalStep(previewScene)} />
                    </div>
                  </>
                ) : (
                  <div className="flex h-full min-h-64 flex-col items-center justify-center gap-2 text-center text-sm text-muted-foreground">
                    <Loader2 className="h-5 w-5 animate-spin" />
                    生成第一个场景后会在这里显示预览
                  </div>
                )}
              </div>
            </div>
          )}

          {phase === "done" && detail && (
            <div className="mx-auto flex max-w-lg flex-col items-center gap-4 py-10 text-center">
              <div className="flex h-14 w-14 items-center justify-center rounded-2xl bg-lime-500/10 text-lime-600 dark:text-lime-500">
                <CheckCircle2 className="h-7 w-7" />
              </div>
              <div>
                <h3 className="font-brand-heading text-lg font-semibold">生成完成</h3>
                <p className="mt-1 text-sm text-muted-foreground">
                  {detail.outline.length} 个场景，成功 {okCount}，失败 {failCount}
                </p>
              </div>
              {failCount > 0 && (
                <Button variant="outline" className="max-md:h-11" onClick={retryFailed} disabled={retrying}>
                  <RotateCcw className={`mr-1.5 h-4 w-4 ${retrying ? "animate-spin" : ""}`} />
                  重试失败场景
                </Button>
              )}
              <Button className="max-md:h-11" onClick={openPlayer}>
                <Play className="mr-1.5 h-4 w-4" />
                打开讲解播放器
              </Button>
            </div>
          )}

          {phase === "error" && (
            <div className="flex h-full min-h-56 flex-col items-center justify-center gap-3 text-center">
              <XCircle className="h-7 w-7 text-destructive" />
              <p className="text-sm text-destructive">{errorMsg ?? "生成失败"}</p>
              <Button variant="outline" className="max-md:h-11" onClick={() => setPhase("form")}>返回设置</Button>
            </div>
          )}
        </div>

        <div className="flex shrink-0 items-center justify-end gap-2 border-t border-border/40 px-4 py-3">
          {phase === "generating" && (
            <>
              <Button variant="outline" className="max-md:h-11" onClick={cancel}>取消</Button>
              {okCount > 0 && detail && (
                <Button variant="secondary" className="max-md:h-11" onClick={() => setPreviewLectureId(detail.id)}>
                  <Play className="mr-1.5 h-4 w-4" />
                  预览已完成场景
                </Button>
              )}
            </>
          )}
          {phase === "review" && (
            <Button variant="outline" className="max-md:h-11" onClick={() => setPhase("form")}>返回修改</Button>
          )}
        </div>
      </div>

      {previewLectureId && (
        <LectureViewModal
          lectureId={previewLectureId}
          title="讲解文稿预览"
          onClose={() => setPreviewLectureId(null)}
        />
      )}
    </div>
  );
}

export function LectureViewModal({
  lectureId,
  title,
  onClose,
}: {
  lectureId: number;
  title?: string;
  onClose: () => void;
}) {
  const modalRef = useRef<HTMLDivElement>(null);
  useModalAccessibility(modalRef, onClose);

  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center bg-black/40 p-0 backdrop-blur-[2px] md:p-5" role="dialog" aria-modal="true">
      <div
        ref={modalRef}
        tabIndex={-1}
        className="relative flex h-full w-full max-w-6xl flex-col overflow-hidden rounded-none border-0 bg-background shadow-lg outline-none animate-card-enter md:h-[92vh] md:rounded-2xl md:border md:border-border/40"
      >
        <LecturePlayer lectureId={lectureId} initialTitle={title} onClose={onClose} />
      </div>
    </div>
  );
}
