"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  ChevronLeft,
  ChevronRight,
  Download,
  Maximize2,
  Minimize2,
  Pencil,
  Play,
  Pause,
  RefreshCw,
  RotateCcw,
  Trash2,
  X,
  Loader2,
  BookOpenText,
} from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import {
  deleteLecture,
  exportLectureMarkdown,
  getLectureDetail,
  regenerateLectureScene,
  renameLecture,
  updateLectureScene,
  type LectureDetail,
  type NarrationSegment,
} from "@/lib/lecture";
import { LectureTemplateStage } from "./LectureTemplateStage";
import { resolveVisualStep } from "@/lib/lectureVisual";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { useRenameDialog } from "@/hooks/useRenameDialog";

interface LecturePlayerProps {
  lectureId: number;
  initialTitle?: string;
  onClose?: () => void;
}

const LECTURE_SPEEDS = [0.75, 1, 1.25, 1.5, 2];

export function LecturePlayer({ lectureId, initialTitle, onClose }: LecturePlayerProps) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const { askRename, dialog: renameDialog } = useRenameDialog();
  const [detail, setDetail] = useState<LectureDetail | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [currentIndex, setCurrentIndex] = useState(0);
  const [segmentIndex, setSegmentIndex] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const [scriptOpen, setScriptOpen] = useState(false);
  const [draftSegments, setDraftSegments] = useState<NarrationSegment[]>([]);
  const [saving, setSaving] = useState(false);
  const [regenerating, setRegenerating] = useState(false);
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [speed, setSpeed] = useState(() => {
    if (typeof window === "undefined") return 1;
    const stored = Number(window.localStorage.getItem("edumerge_lecture_speed"));
    return [0.75, 1, 1.25, 1.5, 2].includes(stored) ? stored : 1;
  });
  const containerRef = useRef<HTMLDivElement>(null);
  const mountedRef = useRef(true);
  const lectureIdRef = useRef(lectureId);
  lectureIdRef.current = lectureId;
  const utterRef = useRef<SpeechSynthesisUtterance | null>(null);
  const speedRef = useRef(speed);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      window.speechSynthesis?.cancel();
    };
  }, []);

  useEffect(() => {
    speedRef.current = speed;
    try {
      window.localStorage.setItem("edumerge_lecture_speed", String(speed));
    } catch {}
  }, [speed]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    setDetail(null);
    setCurrentIndex(0);
    setSegmentIndex(0);
    setPlaying(false);
    getLectureDetail(lectureId)
      .then((d) => {
        if (!cancelled && mountedRef.current) setDetail(d);
      })
      .catch((e) => {
        if (!cancelled && mountedRef.current) {
          setError(e instanceof Error ? e.message : "加载讲解文稿失败");
        }
      })
      .finally(() => {
        if (!cancelled && mountedRef.current) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [lectureId]);

  const scenes = useMemo(() => detail?.scenes ?? [], [detail]);
  const currentScene = scenes[currentIndex];
  const narration = useMemo(() => currentScene?.narrationSegments ?? [], [currentScene]);
  const stepCount = Math.max(1, narration.length);
  const sceneDone = segmentIndex >= stepCount;
  const activeSegment = narration[Math.min(segmentIndex, narration.length - 1)];
  const activeVisualStep = currentScene
    ? resolveVisualStep(currentScene, activeSegment, segmentIndex)
    : 1;

  const speakSegment = useCallback((text: string, onDone: () => void) => {
    if (typeof window === "undefined" || !window.speechSynthesis || !window.SpeechSynthesisUtterance) {
      onDone();
      return;
    }
    window.speechSynthesis.cancel();
    const utter = new SpeechSynthesisUtterance(text);
    const zhVoice = window.speechSynthesis.getVoices().find((v) => v.lang.startsWith("zh"));
    if (zhVoice) utter.voice = zhVoice;
    utter.lang = "zh-CN";
    utter.rate = speedRef.current;
    utter.onend = () => {
      if (mountedRef.current) setSpeaking(false);
      onDone();
    };
    utter.onerror = () => {
      if (mountedRef.current) setSpeaking(false);
      onDone();
    };
    utterRef.current = utter;
    setSpeaking(true);
    window.speechSynthesis.speak(utter);
  }, []);

  const stopPlayback = useCallback(() => {
    window.speechSynthesis?.cancel();
    setPlaying(false);
    setSpeaking(false);
  }, []);

  const gotoScene = useCallback((index: number) => {
    stopPlayback();
    setSegmentIndex(0);
    setCurrentIndex(Math.max(0, Math.min(index, Math.max(0, scenes.length - 1))));
  }, [scenes.length, stopPlayback]);

  // 自动播放：按分段朗读，完成后揭示下一步，最后自动进入下一场景。
  useEffect(() => {
    if (!playing || !currentScene || !mountedRef.current) return;
    if (segmentIndex < narration.length) {
      speakSegment(narration[segmentIndex].text, () => {
        if (mountedRef.current) setSegmentIndex((c) => c + 1);
      });
      return;
    }
    if (currentIndex < scenes.length - 1) {
      const timer = setTimeout(() => {
        if (!mountedRef.current) return;
        setSegmentIndex(0);
        setCurrentIndex((i) => i + 1);
      }, 650);
      return () => clearTimeout(timer);
    }
    setPlaying(false);
  }, [playing, currentScene, currentIndex, scenes.length, segmentIndex, narration, speakSegment]);

  const togglePlay = useCallback(() => {
    if (playing) {
      stopPlayback();
      return;
    }
    if (!currentScene) return;
    if (sceneDone) {
      if (currentIndex < scenes.length - 1) {
        setSegmentIndex(0);
        setCurrentIndex((i) => i + 1);
      } else {
        setSegmentIndex(0);
      }
    }
    setPlaying(true);
  }, [playing, currentScene, sceneDone, currentIndex, scenes.length, stopPlayback]);

  const stepForward = useCallback(() => {
    if (!currentScene) return;
    if (segmentIndex < narration.length) {
      if (!playing) setSegmentIndex((c) => c + 1);
      return;
    }
    if (currentIndex < scenes.length - 1) {
      setSegmentIndex(0);
      setCurrentIndex((i) => i + 1);
    }
  }, [currentScene, currentIndex, narration.length, playing, segmentIndex, scenes.length]);

  const stepBackward = useCallback(() => {
    if (segmentIndex > 0) {
      setSegmentIndex((c) => c - 1);
      return;
    }
    if (currentIndex > 0) {
      setCurrentIndex((i) => i - 1);
      setSegmentIndex(Math.max(0, (scenes[currentIndex - 1]?.narrationSegments?.length ?? 1) - 1));
    }
  }, [currentIndex, segmentIndex, scenes]);

  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement)?.tagName;
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
      if (e.key === "ArrowRight" || e.key === " ") {
        e.preventDefault();
        stepForward();
      } else if (e.key === "ArrowLeft") {
        e.preventDefault();
        stepBackward();
      } else if (e.key === "p" || e.key === "P") {
        e.preventDefault();
        togglePlay();
      }
    };
    window.addEventListener("keydown", handler);
    return () => window.removeEventListener("keydown", handler);
  }, [stepForward, stepBackward, togglePlay]);

  useEffect(() => {
    const onFsChange = () => setIsFullscreen(!!document.fullscreenElement);
    document.addEventListener("fullscreenchange", onFsChange);
    return () => document.removeEventListener("fullscreenchange", onFsChange);
  }, []);

  const toggleFullscreen = useCallback(() => {
    if (!containerRef.current) return;
    if (document.fullscreenElement) {
      document.exitFullscreen?.().catch(() => {});
    } else {
      containerRef.current.requestFullscreen?.().catch(() => {});
    }
  }, []);

  const cycleSpeed = useCallback(() => {
    setSpeed((prev) => {
      const index = LECTURE_SPEEDS.indexOf(prev);
      return LECTURE_SPEEDS[(index + 1) % LECTURE_SPEEDS.length];
    });
  }, []);

  const openScript = useCallback(() => {
    setDraftSegments(narration.map((s) => ({ ...s })));
    setScriptOpen(true);
  }, [narration]);

  const saveScript = useCallback(async () => {
    if (!detail || !currentScene) return;
    setSaving(true);
    try {
      const updated = await updateLectureScene(detail.id, currentScene.sceneNo, {
        narrationSegments: draftSegments.filter((s) => s.text.trim()),
      });
      setDetail(updated);
      setScriptOpen(false);
      toast.success("讲解稿已保存");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "保存失败");
    } finally {
      setSaving(false);
    }
  }, [currentScene, detail, draftSegments]);

  const regenerateCurrent = useCallback(async () => {
    if (!detail || !currentScene || regenerating) return;
    setRegenerating(true);
    try {
      const updated = await regenerateLectureScene(detail.id, currentScene.sceneNo);
      setDetail(updated);
      setSegmentIndex(0);
      stopPlayback();
      toast.success(`第 ${currentScene.sceneNo} 个场景已重新生成`);
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "重新生成失败");
    } finally {
      setRegenerating(false);
    }
  }, [currentScene, detail, regenerating, stopPlayback]);

  const renameCurrent = useCallback(async () => {
    if (!detail) return;
    const title = await askRename(detail.title, {
      title: "重命名讲解文稿",
      description: "修改后的标题会显示在播放器与文稿列表中。",
    });
    if (!title || title === detail.title) return;
    try {
      await renameLecture(detail.id, title);
      setDetail((d) => (d ? { ...d, title } : d));
      toast.success("已重命名");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "重命名失败");
    }
  }, [askRename, detail]);

  const removeCurrent = useCallback(async () => {
    if (!detail) return;
    const confirmed = await confirm({
      title: "删除讲解文稿",
      description: `确定删除「${detail.title}」？此操作不可恢复。`,
      confirmLabel: "删除",
      destructive: true,
    });
    if (!confirmed) return;
    try {
      await deleteLecture(detail.id);
      toast.success("已删除");
      onClose?.();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "删除失败");
    }
  }, [confirm, detail, onClose]);

  const downloadMarkdown = useCallback(async () => {
    if (!detail) return;
    try {
      const text = await exportLectureMarkdown(detail.id);
      const blob = new Blob([text], { type: "text/markdown;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${detail.title}.md`;
      a.click();
      URL.revokeObjectURL(url);
      toast.success("讲解稿已导出");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "导出失败");
    }
  }, [detail]);

  const currentNarration = narration[segmentIndex]?.text ?? (sceneDone ? "本场景讲解完成" : "");
  const progressPercent = scenes.length
    ? ((currentIndex + (segmentIndex / Math.max(1, stepCount))) / scenes.length) * 100
    : 0;

  return (
    <div
      ref={containerRef}
      className="relative flex h-full min-h-[60vh] flex-col overflow-hidden border-0 bg-background"
    >
      <div className="flex items-center gap-1 border-b border-border/40 bg-card/70 px-3 py-2">
        <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => gotoScene(currentIndex - 1)} disabled={currentIndex <= 0} aria-label="上一场景">
          <ChevronLeft className="h-4 w-4" />
        </Button>
        <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => gotoScene(currentIndex + 1)} disabled={currentIndex >= scenes.length - 1} aria-label="下一场景">
          <ChevronRight className="h-4 w-4" />
        </Button>
        <span className="ml-1 min-w-16 text-center font-brand-heading text-sm font-semibold tabular-nums text-primary">
          {scenes.length ? `${currentIndex + 1} / ${scenes.length}` : "0 / 0"}
        </span>
        <span className="ml-2 min-w-0 flex-1 truncate font-brand-heading text-sm text-foreground">
          {detail?.title ?? initialTitle ?? "讲解文稿"}
        </span>
        {currentScene && (
          <span className="hidden shrink-0 text-xs text-muted-foreground sm:inline">· {currentScene.title}</span>
        )}
        <div className="ml-auto flex items-center gap-1 border-l border-border/60 pl-1.5">
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex" onClick={togglePlay} disabled={!currentScene} aria-label={playing ? "暂停" : "自动讲解"}>
            {playing ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
          </Button>
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex" onClick={openScript} disabled={!currentScene} aria-label="讲解稿" title="编辑讲解稿">
            <BookOpenText className="h-4 w-4" />
          </Button>
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex" onClick={regenerateCurrent} disabled={regenerating || !currentScene} aria-label="重新生成本场景" title="重新生成本场景">
            <RefreshCw className={`h-4 w-4 ${regenerating ? "animate-spin" : ""}`} />
          </Button>
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex" onClick={downloadMarkdown} aria-label="导出 Markdown" title="导出讲解稿">
            <Download className="h-4 w-4" />
          </Button>
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex" onClick={renameCurrent} disabled={!detail} aria-label="重命名" title="重命名">
            <Pencil className="h-4 w-4" />
          </Button>
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex text-destructive hover:text-destructive" onClick={removeCurrent} disabled={!detail} aria-label="删除" title="删除">
            <Trash2 className="h-4 w-4" />
          </Button>
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={toggleFullscreen} aria-label={isFullscreen ? "退出全屏" : "全屏"} title={isFullscreen ? "退出全屏" : "全屏"}>
            {isFullscreen ? <Minimize2 className="h-4 w-4" /> : <Maximize2 className="h-4 w-4" />}
          </Button>
          {onClose && !isFullscreen && (
            <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={onClose} aria-label="关闭">
              <X className="h-4 w-4" />
            </Button>
          )}
        </div>
      </div>

      <div className="relative min-h-0 flex-1 bg-[var(--surface-paper)] dark:bg-[var(--background)]">
        {loading ? (
          <div className="absolute inset-0 flex items-center justify-center">
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
          </div>
        ) : error ? (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 p-6">
            <p className="text-sm text-destructive">{error}</p>
            <Button variant="outline" size="sm" className="max-md:h-11" onClick={() => window.location.reload()}>重试</Button>
          </div>
        ) : currentScene ? (
          <div className="absolute inset-0">
            <LectureTemplateStage scene={currentScene} visualStep={activeVisualStep} />
          </div>
        ) : (
          <div className="absolute inset-0 flex items-center justify-center p-6 text-center text-sm text-muted-foreground">
            {detail?.status === "DRAFTED" ? "讲解路线已就绪，请先生成正文章节" : "尚未生成讲解场景"}
          </div>
        )}
      </div>

      <div className="shrink-0 border-t border-border/40 bg-card/70 px-3 py-2">
        <div className="h-1 overflow-hidden rounded-full bg-muted" role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(progressPercent)}>
          <div
            className="h-full w-full rounded-full bg-primary transition-transform duration-300 ease-out"
            style={{ transform: `scaleX(${progressPercent / 100})`, transformOrigin: "left" }}
          />
        </div>
        <div className="mt-2 flex min-h-10 items-center gap-2">
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={togglePlay} disabled={!currentScene} aria-label={playing ? "暂停" : "自动讲解"}>
            {playing ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
          </Button>
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => setSegmentIndex(0)} disabled={!currentScene} aria-label="重播当前场景">
            <RotateCcw className="h-4 w-4" />
          </Button>
          <Button
            variant="ghost"
            size="sm"
            className="max-md:h-11 max-md:w-11 tabular-nums"
            onClick={cycleSpeed}
            aria-label="讲解倍速"
            title="切换讲解倍速"
          >
            {speed}x
          </Button>
          <div className="min-w-0 flex-1">
            <p className="truncate text-xs leading-relaxed text-foreground/80">{currentNarration}</p>
            {currentScene && (
              <p className="mt-0.5 hidden truncate text-[11px] text-muted-foreground sm:block">
                {sceneDone ? "点击下一场景或继续播放" : `空格继续 · ${segmentIndex + 1} / ${stepCount}`}
              </p>
            )}
          </div>
          <span className="hidden shrink-0 text-[11px] text-muted-foreground sm:inline">
            {speaking ? "朗读中" : playing ? "播放中" : "手动"}
          </span>
        </div>
      </div>

      {scenes.length > 1 && (
        <div className="flex shrink-0 items-center justify-center border-t border-border/40 bg-card/60 px-3 py-2">
          <div className="flex max-w-full items-center gap-1.5 overflow-x-auto">
            {scenes.map((scene, i) => {
              const isCurrent = i === currentIndex;
              const isFailed = scene.status === "FAILED";
              return (
                <button
                  key={scene.sceneNo}
                  type="button"
                  onClick={() => gotoScene(i)}
                  aria-label={`跳到第 ${scene.sceneNo} 个场景`}
                  className={`h-8 min-w-8 shrink-0 rounded-md px-1.5 text-xs font-medium tabular-nums transition-[transform,color,background-color,border-color] duration-150 active:scale-[0.96] max-md:h-11 max-md:min-w-11 ${
                    isCurrent
                      ? "bg-primary text-primary-foreground"
                      : isFailed
                        ? "border border-dashed border-amber-500/60 bg-amber-500/10 text-amber-700 dark:text-amber-400"
                        : "bg-muted text-muted-foreground hover:bg-accent"
                  }`}
                >
                  {scene.sceneNo}
                </button>
              );
            })}
          </div>
        </div>
      )}

      {scriptOpen && currentScene && (
        <div className="absolute inset-y-0 right-0 z-10 flex w-full max-w-sm animate-in flex-col border-l border-border/50 bg-background/95 backdrop-blur duration-200 ease-out slide-in-from-right-3 fade-in">
          <div className="flex items-center justify-between border-b border-border/40 px-3 py-2.5">
            <div>
              <p className="text-sm font-semibold">讲解稿</p>
              <p className="text-[11px] text-muted-foreground">第 {currentScene.sceneNo} 个场景</p>
            </div>
            <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => setScriptOpen(false)} aria-label="关闭讲解稿">
              <X className="h-4 w-4" />
            </Button>
          </div>
          <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-3">
            {draftSegments.map((segment, i) => (
              <label key={i} className="block">
                <span className="mb-1 block text-[11px] font-medium text-muted-foreground">讲解段 {i + 1}</span>
                <textarea
                  value={segment.text}
                  onChange={(e) => {
                    setDraftSegments((prev) =>
                      prev.map((s, idx) => (idx === i ? { ...s, text: e.target.value } : s)),
                    );
                  }}
                  rows={4}
                  className="w-full resize-y rounded-lg border border-border/50 bg-muted/30 px-3 py-2 text-sm leading-relaxed outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
                />
              </label>
            ))}
          </div>
          <div className="border-t border-border/40 p-3">
            <Button size="sm" className="w-full max-md:h-11" onClick={saveScript} disabled={saving}>
              {saving ? "保存中" : "保存本场景"}
            </Button>
          </div>
        </div>
      )}

      {confirmDialog}
      {renameDialog}
    </div>
  );
}
