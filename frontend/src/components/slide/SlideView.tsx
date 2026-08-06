"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  ChevronLeft, ChevronRight, Maximize2, Minimize2, Volume2, VolumeX, X, RotateCcw, Loader2,
} from "lucide-react";
import { request } from "@/lib/api";
import { sanitizeSlideHtml, extractSlideText } from "@/lib/sanitizeHtml";
import { renderSlideMermaid } from "@/lib/slideRender";
import { SlidePageFrame } from "./SlidePageFrame";

interface SlidePageMeta {
  pageIndex: number;
  pageTitle: string;
  status: string;
  errorMsg?: string | null;
}

interface SlideDetail {
  id: number;
  docId: number;
  title: string;
  status: string;
  totalPages: number;
  pages: SlidePageMeta[];
}

interface SlideViewProps {
  slideId: number;
  initialTitle?: string;
  className?: string;
  onClose?: () => void;
}

/**
 * 演示文稿播放器 — 懒渲染(当前页+预取下一页) + 沙箱 iframe + 键盘/动画步进 + Web Speech 旁白
 */
export function SlideView({ slideId, initialTitle, className = "", onClose }: SlideViewProps) {
  const [detail, setDetail] = useState<SlideDetail | null>(null);
  const [currentIndex, setCurrentIndex] = useState(1);
  const [htmlCache, setHtmlCache] = useState<Map<number, string>>(new Map());
  const [loading, setLoading] = useState(false);
  const [pageError, setPageError] = useState<string | null>(null);
  const [stepSignal, setStepSignal] = useState(0);
  const [animState, setAnimState] = useState<{ revealCount: number; stepIndex: number }>({ revealCount: 0, stepIndex: 0 });
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const containerRef = useRef<HTMLDivElement>(null);
  const speechRef = useRef<SpeechSynthesisUtterance | null>(null);

  const currentPage = detail?.pages.find((p) => p.pageIndex === currentIndex);

  // ── 加载详情 ──
  useEffect(() => {
    let cancelled = false;
    setDetail(null);
    setHtmlCache(new Map());
    setCurrentIndex(1);
    setPageError(null);
    request<SlideDetail>(`/slides/${slideId}`)
      .then((d) => {
        if (cancelled) return;
        setDetail(d);
      })
      .catch((e) => {
        if (!cancelled) setPageError(e instanceof Error ? e.message : "加载文稿失败");
      });
    return () => { cancelled = true; };
  }, [slideId]);

  // ── 加载单页(清洗 + mermaid 渲染 + 缓存) ──
  const loadPage = useCallback(async (pageIndex: number, force = false) => {
    if (!force && htmlCache.has(pageIndex)) return;
    setLoading(true);
    setPageError(null);
    try {
      const data = await request<{ htmlContent: string }>(`/slides/${slideId}/page/${pageIndex}`);
      const sanitized = sanitizeSlideHtml(data.htmlContent ?? "");
      const rendered = await renderSlideMermaid(sanitized);
      setHtmlCache((prev) => {
        const next = new Map(prev);
        next.set(pageIndex, rendered);
        return next;
      });
      // 注意: 翻页后 iframe 重新加载(slide-player 自动重置动画), 这里不递增 stepSignal,
      // 否则 SlidePageFrame 会把信号误当"步进"转发, 导致新页第一项动画被自动揭示
    } catch (e) {
      setPageError(e instanceof Error ? e.message : "页面加载失败");
    } finally {
      setLoading(false);
    }
  }, [slideId, htmlCache]);

  // 首次/翻页加载
  useEffect(() => {
    if (!detail) return;
    void loadPage(currentIndex);
    // 预取下一页
    if (currentIndex < (detail.totalPages || 1)) void loadPage(currentIndex + 1);
  }, [detail, currentIndex, loadPage]);

  // ── 全屏(先于键盘 effect 定义, 避免 TDZ) ──
  const toggleFullscreen = useCallback(() => {
    if (!containerRef.current) return;
    if (document.fullscreenElement) {
      document.exitFullscreen?.().catch(() => {});
    } else {
      containerRef.current.requestFullscreen?.().catch(() => {});
    }
  }, []);

  useEffect(() => {
    const onFsChange = () => setIsFullscreen(!!document.fullscreenElement);
    document.addEventListener("fullscreenchange", onFsChange);
    return () => document.removeEventListener("fullscreenchange", onFsChange);
  }, []);

  // ── 键盘控制(用 ref 读取最新状态, 只绑定一次) ──
  const keyStateRef = useRef({ animState, detail, isFullscreen });
  keyStateRef.current = { animState, detail, isFullscreen };

  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement)?.tagName;
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
      const { animState: anim, detail: d, isFullscreen: fs } = keyStateRef.current;
      const total = d?.totalPages ?? 1;
      if (e.key === "ArrowRight" || e.key === "PageDown" || e.key === " ") {
        e.preventDefault();
        if (e.key === " " && anim.revealCount > 0 && anim.stepIndex < anim.revealCount) {
          setStepSignal((s) => s + 1); // 空格优先步进动画
        } else {
          setCurrentIndex((i) => Math.min(i + 1, total));
        }
      } else if (e.key === "ArrowLeft" || e.key === "PageUp") {
        e.preventDefault();
        setCurrentIndex((i) => Math.max(i - 1, 1));
      } else if (e.key === "f" || e.key === "F") {
        toggleFullscreen();
      } else if (e.key === "Escape" && fs) {
        document.exitFullscreen?.().catch(() => {});
      }
    };
    window.addEventListener("keydown", handler);
    return () => window.removeEventListener("keydown", handler);
  }, [toggleFullscreen]);

  const nextPage = useCallback(() => {
    setCurrentIndex((i) => Math.min(i + 1, detail?.totalPages ?? 1));
  }, [detail]);

  const prevPage = useCallback(() => {
    setCurrentIndex((i) => Math.max(i - 1, 1));
  }, []);

  // ── 旁白 (Web Speech API, 零服务器成本) ──
  const toggleSpeak = useCallback(() => {
    if (speaking) {
      window.speechSynthesis?.cancel();
      setSpeaking(false);
      return;
    }
    const html = htmlCache.get(currentIndex);
    if (!html || typeof window === "undefined" || !window.speechSynthesis) return;
    const text = extractSlideText(html);
    if (!text) return;
    const utter = new SpeechSynthesisUtterance(text);
    const zhVoice = window.speechSynthesis.getVoices().find((v) => v.lang.startsWith("zh"));
    if (zhVoice) utter.voice = zhVoice;
    utter.lang = "zh-CN";
    utter.onend = () => setSpeaking(false);
    utter.onerror = () => setSpeaking(false);
    speechRef.current = utter;
    window.speechSynthesis.cancel();
    window.speechSynthesis.speak(utter);
    setSpeaking(true);
  }, [speaking, htmlCache, currentIndex]);

  // ── 视图 ──
  const pageHtml = htmlCache.get(currentIndex);
  const isAnimating = animState.revealCount > 0 && animState.stepIndex < animState.revealCount;
  const progress = detail ? `${currentIndex} / ${detail.totalPages}` : "—";

  return (
    <div ref={containerRef} className={`flex flex-col overflow-hidden rounded-xl border border-border/40 bg-background ${className}`}>
      {/* 工具栏 */}
      <div className="flex items-center gap-1 border-b border-border/40 px-3 py-2">
        <Button variant="ghost" size="sm" onClick={prevPage} disabled={currentIndex <= 1} aria-label="上一页">
          <ChevronLeft className="h-4 w-4" />
        </Button>
        <Button variant="ghost" size="sm" onClick={nextPage} disabled={!detail || currentIndex >= (detail.totalPages || 1)} aria-label="下一页">
          <ChevronRight className="h-4 w-4" />
        </Button>
        <span className="ml-2 min-w-16 text-center text-xs tabular-nums text-muted-foreground">{progress}</span>
        <span className="ml-1 truncate text-sm font-medium">{detail?.title ?? initialTitle ?? "演示文稿"}</span>
        <span className="ml-1 hidden text-xs text-muted-foreground sm:inline">
          {currentPage?.pageTitle ? `· ${currentPage.pageTitle}` : ""}
        </span>
        {isAnimating && (
          <span className="ml-2 hidden text-[11px] text-amber-600 dark:text-amber-400 md:inline">
            空格继续({animState.stepIndex}/{animState.revealCount})
          </span>
        )}
        <div className="ml-auto flex items-center gap-1">
          <Button variant="ghost" size="sm" onClick={toggleSpeak} aria-label="朗读本页" title="朗读本页 (Ctrl+Space)">
            {speaking ? <VolumeX className="h-4 w-4" /> : <Volume2 className="h-4 w-4" />}
          </Button>
          <Button variant="ghost" size="sm" onClick={toggleFullscreen} aria-label="全屏">
            {isFullscreen ? <Minimize2 className="h-4 w-4" /> : <Maximize2 className="h-4 w-4" />}
          </Button>
          {onClose && (
            <Button variant="ghost" size="sm" onClick={onClose} aria-label="关闭">
              <X className="h-4 w-4" />
            </Button>
          )}
        </div>
      </div>

      {/* 内容区 */}
      <div className="relative min-h-[420px] flex-1 bg-white dark:bg-[#111113]">
        {loading && !pageHtml ? (
          <div className="absolute inset-0 flex items-center justify-center">
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
          </div>
        ) : pageError && !pageHtml ? (
          <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 p-6">
            <p className="text-sm text-destructive">{pageError}</p>
            <Button variant="outline" size="sm" onClick={() => loadPage(currentIndex, true)}>
              <RotateCcw className="mr-1 h-3.5 w-3.5" /> 重试
            </Button>
          </div>
        ) : pageHtml ? (
          <SlidePageFrame
            html={pageHtml}
            stepSignal={stepSignal}
            onStateChange={setAnimState}
          />
        ) : (
          <div className="absolute inset-0 flex items-center justify-center text-sm text-muted-foreground">
            该页内容不可用
          </div>
        )}
      </div>
    </div>
  );
}
