"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  ChevronLeft, ChevronRight, Maximize2, Minimize2, Volume2, VolumeX, X, RotateCcw, Loader2,
  Pencil, Trash2, RefreshCw,
} from "lucide-react";
import { toast } from "sonner";
import { request } from "@/lib/api";
import { sanitizeSlideHtml, extractSlideText, extractNarration } from "@/lib/sanitizeHtml";
import { renderSlideMermaid } from "@/lib/slideRender";
import { SlidePageFrame } from "./SlidePageFrame";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { useRenameDialog } from "@/hooks/useRenameDialog";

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
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const { askRename, dialog: renameDialog } = useRenameDialog();
  const [detail, setDetail] = useState<SlideDetail | null>(null);
  const [currentIndex, setCurrentIndex] = useState(1);
  const [htmlCache, setHtmlCache] = useState<Map<number, string>>(new Map());
  const [loading, setLoading] = useState(false);
  const [pageError, setPageError] = useState<string | null>(null);
  /** 单页接口返回的生成中标记(后端对未生成页返回 status=GENERATING, 前端据此显示"该页正在生成中") */
  const [pageStatus, setPageStatus] = useState<string | null>(null);
  const [stepSignal, setStepSignal] = useState(0);
  /** 重做本页后递增, 通知 iframe 重置动画(与 stepSignal 分离: 重做不揭示新页第一项动画) */
  const [resetSignal, setResetSignal] = useState(0);
  const [animState, setAnimState] = useState<{ revealCount: number; stepIndex: number }>({ revealCount: 0, stepIndex: 0 });
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const containerRef = useRef<HTMLDivElement>(null);
  const speechRef = useRef<SpeechSynthesisUtterance | null>(null);
  /** React 18 double-mount 安全(CLAUDE.md 三重防护): cleanup 不 abort, 只置标志 */
  const mountedRef = useRef(true);
  /** 当前 slideId 快照: loadPage 的异步响应据此判定是否仍属于当前文稿(防跨文稿写缓存) */
  const slideIdRef = useRef(slideId);
  slideIdRef.current = slideId;

  // mount 生命周期: 第二次 mount 时恢复 mounted 标志(useRef(true) 只初始化一次)
  useEffect(() => {
    mountedRef.current = true;
    return () => { mountedRef.current = false; };
  }, []);

  const currentPage = detail?.pages.find((p) => p.pageIndex === currentIndex);

  // ── 加载详情 ──
  useEffect(() => {
    let cancelled = false;
    setDetail(null);
    setHtmlCache(new Map());
    setCurrentIndex(1);
    setPageError(null);
    setPageStatus(null);
    request<SlideDetail>(`/slides/${slideId}`)
      .then((d) => {
        if (cancelled || !mountedRef.current) return;
        setDetail(d);
      })
      .catch((e) => {
        if (!cancelled && mountedRef.current) setPageError(e instanceof Error ? e.message : "加载文稿失败");
      });
    return () => { cancelled = true; };
  }, [slideId]);

  // ── 加载单页(清洗 + mermaid 渲染 + 缓存) ──
  const loadPage = useCallback(async (pageIndex: number, force = false) => {
    if (!force && htmlCache.has(pageIndex)) return;
    setLoading(true);
    setPageError(null);
    setPageStatus(null);
    try {
      const data = await request<{ htmlContent: string; status?: string; message?: string }>(
        `/slides/${slideId}/page/${pageIndex}`,
      );
      // 跨文稿守卫: 快速切换 slideId 时, 旧文稿的在途响应不得写入新缓存
      if (!mountedRef.current || slideIdRef.current !== slideId) return;
      setPageStatus(data.status ?? null);
      if (data.status === "GENERATING" || !data.htmlContent) {
        return; // 页未生成(生成中/部分完成): 渲染层显示"该页正在生成中", 不写入缓存
      }
      const sanitized = sanitizeSlideHtml(data.htmlContent);
      const rendered = await renderSlideMermaid(sanitized);
      if (!mountedRef.current || slideIdRef.current !== slideId) return;
      setHtmlCache((prev) => {
        const next = new Map(prev);
        next.set(pageIndex, rendered);
        return next;
      });
      // 注意: 翻页后 iframe 重新加载(slide-player 自动重置动画), 这里不递增 stepSignal,
      // 否则 SlidePageFrame 会把信号误当"步进"转发, 导致新页第一项动画被自动揭示
    } catch (e) {
      if (!mountedRef.current || slideIdRef.current !== slideId) return;
      setPageError(e instanceof Error ? e.message : "页面加载失败");
    } finally {
      if (mountedRef.current && slideIdRef.current === slideId) setLoading(false);
    }
  }, [slideId, htmlCache]);

  // 首次/翻页加载
  useEffect(() => {
    if (!detail) return;
    void loadPage(currentIndex);
    // 预取下一页
    if (currentIndex < (detail.totalPages || 1)) void loadPage(currentIndex + 1);
  }, [detail, currentIndex, loadPage]);

  // 生成中轮询: 文稿仍 GENERATING 时每 3s 刷新详情+当前页 —
  // 生成期间打开播放器, 已生成页立即可看, 新页完成自动点亮(流式查看体验)
  useEffect(() => {
    if (!detail || detail.status !== "GENERATING") return;
    const timer = setInterval(() => {
      if (!mountedRef.current || slideIdRef.current !== slideId) return;
      request<SlideDetail>(`/slides/${slideId}`)
        .then((d) => {
          if (!mountedRef.current || slideIdRef.current !== slideId) return;
          setDetail(d);
          // 当前停留页若已生成且未入缓存 → 立即加载(此前显示"该页正在生成中")
          const cur = d.pages.find((p) => p.pageIndex === currentIndex);
          if (cur?.status === "COMPLETE" && !htmlCache.has(currentIndex)) {
            void loadPage(currentIndex);
          }
        })
        .catch(() => {});
    }, 3000);
    return () => clearInterval(timer);
  }, [detail, slideId, currentIndex, htmlCache, loadPage]);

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

  /** 统一按键处理: window 键盘与 iframe 内键盘转发(SlidePageFrame.onFrameKeyDown)都走这里 */
  const handleKey = useCallback((key: string) => {
    const { animState: anim, detail: d, isFullscreen: fs } = keyStateRef.current;
    const total = d?.totalPages ?? 1;
    if (key === "ArrowRight" || key === "PageDown" || key === " ") {
      if (key === " " && anim.revealCount > 0 && anim.stepIndex < anim.revealCount) {
        setStepSignal((s) => s + 1); // 空格优先步进动画
      } else {
        setCurrentIndex((i) => Math.min(i + 1, total));
      }
    } else if (key === "ArrowLeft" || key === "PageUp") {
      setCurrentIndex((i) => Math.max(i - 1, 1));
    } else if (key === "f" || key === "F") {
      toggleFullscreen();
    } else if (key === "Escape" && fs) {
      document.exitFullscreen?.().catch(() => {});
    }
  }, [toggleFullscreen]);

  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement)?.tagName;
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
      if (["ArrowRight", "ArrowLeft", "PageDown", "PageUp", " ", "f", "F", "Escape"].includes(e.key)) {
        e.preventDefault(); // 阻止页面默认滚动等
        handleKey(e.key);
      }
    };
    window.addEventListener("keydown", handler);
    return () => window.removeEventListener("keydown", handler);
  }, [handleKey]);

  const nextPage = useCallback(() => {
    setCurrentIndex((i) => Math.min(i + 1, detail?.totalPages ?? 1));
  }, [detail]);

  const prevPage = useCallback(() => {
    setCurrentIndex((i) => Math.max(i - 1, 1));
  }, []);

  // ── 旁白 (Web Speech API, 零服务器成本; 优先朗读 LLM 生成的讲解稿 narration) ──
  const toggleSpeak = useCallback(() => {
    if (speaking) {
      window.speechSynthesis?.cancel();
      setSpeaking(false);
      return;
    }
    const html = htmlCache.get(currentIndex);
    if (!html || typeof window === "undefined" || !window.speechSynthesis) return;
    // 讲解稿优先, 无则回退正文
    const narration = extractNarration(html);
    const text = narration || extractSlideText(html);
    if (!text) return;
    const utter = new SpeechSynthesisUtterance(text);
    const zhVoice = window.speechSynthesis.getVoices().find((v) => v.lang.startsWith("zh"));
    if (zhVoice) utter.voice = zhVoice;
    utter.lang = "zh-CN";
    utter.rate = 0.98; // 讲解略慢于默认
    utter.onend = () => { if (mountedRef.current) setSpeaking(false); };
    utter.onerror = () => { if (mountedRef.current) setSpeaking(false); };
    speechRef.current = utter;
    window.speechSynthesis.cancel();
    window.speechSynthesis.speak(utter);
    setSpeaking(true);
  }, [speaking, htmlCache, currentIndex]);

  // 卸载时停止旁白(否则语音继续朗读, onend 对已卸载组件 setState)
  useEffect(() => () => {
    window.speechSynthesis?.cancel();
  }, []);

  // ── 重做本页(调用后端重生成单页, 参数从 slides 表读取) ──
  const [regenerating, setRegenerating] = useState(false);
  const redoPage = useCallback(async () => {
    if (!detail || regenerating) return;
    setRegenerating(true);
    try {
      await request(`/slides/${slideId}/retry`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ pageIndexes: [currentIndex] }),
      });
      toast.success(`第 ${currentIndex} 页已重新生成`);
      // 重做走 reset 信号: 不递增 stepSignal, 避免新页第一项动画被自动揭示
      setResetSignal((s) => s + 1);
      await loadPage(currentIndex, true);
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "重新生成失败");
    } finally {
      setRegenerating(false);
    }
  }, [detail, regenerating, slideId, currentIndex, loadPage]);

  // ── 重命名 ──
  const renameSlide = useCallback(async () => {
    if (!detail) return;
    const title = await askRename(detail.title, {
      title: "重命名演示文稿",
      description: "修改后的标题会显示在播放器与文稿列表中。",
    });
    if (!title || title === detail.title) return;
    request<void>(`/slides/${slideId}`, {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ title }),
    })
      .then(() => {
        setDetail((d) => (d ? { ...d, title } : d));
        toast.success("已重命名");
      })
      .catch((e) => toast.error(e instanceof Error ? e.message : "重命名失败"));
  }, [askRename, detail, slideId]);

  // ── 删除 ──
  const deleteSlide = useCallback(async () => {
    if (!detail) return;
    const confirmed = await confirm({
      title: "删除演示文稿",
      description: `确定删除「${detail.title}」？此操作不可恢复。`,
      confirmLabel: "删除",
      destructive: true,
    });
    if (!confirmed) return;
    request<void>(`/slides/${slideId}`, { method: "DELETE" })
      .then(() => {
        toast.success("已删除");
        onClose?.();
      })
      .catch((e) => toast.error(e instanceof Error ? e.message : "删除失败"));
  }, [confirm, detail, onClose, slideId]);

  // ── 视图 ──
  const pageHtml = htmlCache.get(currentIndex);
  const isAnimating = animState.revealCount > 0 && animState.stepIndex < animState.revealCount;
  const progress = detail ? `${currentIndex} / ${detail.totalPages}` : "—";

  return (
    <div ref={containerRef} className={`flex h-full flex-col overflow-hidden border-0 bg-background ${className}`}>
      {/* 工具栏: 翻页组 + 标题 + 分组动作(border-l 分隔) */}
      <div className="flex items-center gap-1 border-b border-border/40 bg-card/60 px-3 py-2">
        <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={prevPage} disabled={currentIndex <= 1} aria-label="上一页">
          <ChevronLeft className="h-4 w-4" />
        </Button>
        <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={nextPage} disabled={!detail || currentIndex >= (detail.totalPages || 1)} aria-label="下一页">
          <ChevronRight className="h-4 w-4" />
        </Button>
        <span className="ml-1 min-w-14 text-center font-brand-heading text-base font-semibold tabular-nums text-primary">
          {progress}
        </span>
        <span className="ml-2 min-w-0 flex-1 truncate font-brand-heading text-sm text-foreground">
          {detail?.title ?? initialTitle ?? "演示文稿"}
        </span>
        <span className="hidden shrink-0 text-xs text-muted-foreground sm:inline">
          {currentPage?.pageTitle ? `· ${currentPage.pageTitle}` : ""}
        </span>
        {isAnimating && (
          <span className="ml-2 hidden shrink-0 text-[11px] text-amber-600 dark:text-amber-400 md:inline">
            空格继续({animState.stepIndex}/{animState.revealCount})
          </span>
        )}
        {/* 播放组(移动端隐藏重做, 避免工具条溢出; 全屏时收敛) */}
        <div className={`ml-auto flex items-center gap-1 border-l border-border/60 pl-1.5 ${isFullscreen ? "hidden" : ""}`}>
          <Button variant="ghost" size="sm" className="hidden max-md:h-11 max-md:w-11 md:inline-flex" onClick={redoPage} disabled={regenerating || !detail} aria-label="重做本页" title="重新生成当前页">
            <RefreshCw className={`h-4 w-4 ${regenerating ? "animate-spin" : ""}`} />
          </Button>
          <Button
            variant="ghost"
            size="sm"
            className={`max-md:h-11 max-md:w-11 ${speaking ? "bg-primary/10 text-primary" : ""}`}
            onClick={toggleSpeak}
            aria-label={speaking ? "停止朗读" : "讲解朗读"}
            aria-pressed={speaking}
            title={speaking ? "停止朗读" : "讲解朗读"}
          >
            {speaking ? <VolumeX className="h-4 w-4" /> : <Volume2 className="h-4 w-4" />}
          </Button>
        </div>
        {/* 管理组(仅桌面, 全屏时收敛) */}
        {detail && (
          <div className={`hidden items-center gap-1 border-l border-border/60 pl-1.5 md:flex ${isFullscreen ? "!hidden" : ""}`}>
            <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={renameSlide} aria-label="重命名" title="重命名文稿">
              <Pencil className="h-4 w-4" />
            </Button>
            <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11 text-destructive hover:text-destructive" onClick={deleteSlide} aria-label="删除" title="删除文稿">
              <Trash2 className="h-4 w-4" />
            </Button>
          </div>
        )}
        {/* 显示组(全屏时仅剩退出) */}
        <div className="flex items-center gap-1 border-l border-border/60 pl-1.5">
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

      {/* 内容区: 舞台占满剩余空间(米白纸感, 见 DESIGN.md surface-paper), 内容超高时 iframe 内滚动 */}
      {/* 注意: 不能加 aspect-video — flex column 中 flex-1+aspect-ratio 组合会令高度塌陷为 0, 非全屏时内容空白 */}
      <div className="relative mx-auto w-full max-w-5xl flex-1 overflow-hidden bg-[var(--surface-paper)] dark:bg-[var(--background)]">
        <div className="absolute inset-0 flex flex-col">
          <div className="relative w-full min-h-0 flex-1">
            {loading && !pageHtml ? (
              <div className="absolute inset-0 flex items-center justify-center">
                <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
              </div>
            ) : pageError && !pageHtml ? (
              <div className="absolute inset-0 flex flex-col items-center justify-center gap-3 p-6">
                <p className="text-sm text-destructive">{pageError}</p>
                <Button variant="outline" size="sm" className="max-md:h-11" onClick={() => loadPage(currentIndex, true)}>
                  <RotateCcw className="mr-1 h-3.5 w-3.5" /> 重试
                </Button>
              </div>
            ) : pageHtml ? (
              <SlidePageFrame
                html={pageHtml}
                stepSignal={stepSignal}
                resetSignal={resetSignal}
                onFrameKeyDown={handleKey}
                onStateChange={setAnimState}
              />
            ) : pageStatus === "GENERATING" ? (
              <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 text-sm text-muted-foreground">
                <Loader2 className="h-5 w-5 animate-spin" />
                该页正在生成中
              </div>
            ) : (
              <div className="absolute inset-0 flex items-center justify-center text-sm text-muted-foreground">
                当前页尚未生成，可稍后重试或重新生成当前页
              </div>
            )}
          </div>
        </div>
      </div>

      {/* 讲解行程条: 每页一格(页码+状态), 当前页赤陶点亮, 已读页底部青柠线, 失败页琥珀虚线; 点击直接跳页 */}
      {detail && detail.pages.length > 1 && (
        <div className="flex items-center justify-center border-t border-border/40 bg-card/60 px-3 py-2.5">
          <div className="flex max-w-full items-center gap-1.5 overflow-x-auto">
            {detail.pages.map((p) => {
              const idx = p.pageIndex;
              const isCurrent = idx === currentIndex;
              const isFailed = p.status === "FAILED";
              const isPast = idx < currentIndex;
              return (
                <button
                  key={idx}
                  type="button"
                  onClick={() => setCurrentIndex(idx)}
                  aria-label={`跳到第 ${idx} 页${isFailed ? "（失败页）" : ""}`}
                  aria-current={isCurrent ? "page" : undefined}
                  className={`h-7 min-w-7 shrink-0 rounded-md px-1.5 text-xs font-medium tabular-nums transition-[transform,color,background-color,border-color] duration-150 active:scale-[0.96] max-md:h-11 max-md:min-w-11 ${
                    isCurrent
                      ? "border-b-2 border-transparent bg-primary text-primary-foreground shadow-[0_0_10px_-3px] shadow-primary/25"
                      : isFailed
                        ? "border border-dashed border-amber-500/60 bg-amber-500/10 text-amber-700 hover:bg-amber-500/20 dark:text-amber-400"
                        : isPast
                          ? "border-b-2 border-emerald-500/70 bg-secondary text-foreground/70 hover:bg-accent"
                          : "border-b-2 border-transparent bg-muted text-muted-foreground hover:bg-accent"
                  }`}
                >
                  {idx}
                </button>
              );
            })}
          </div>
        </div>
      )}
      {confirmDialog}
      {renameDialog}
    </div>
  );
}
