"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { Loader2, X, CheckCircle2, XCircle, Play, RotateCcw, Presentation } from "lucide-react";
import { generateSlideStream, retrySlideFailedPages, type SlideGenerateParams, type OutlinePageItem } from "@/lib/slideGenerate";
import { SlideView } from "./SlideView";
import { useModalAccessibility } from "@/hooks/useModalAccessibility";

interface SlideGeneratePanelProps {
  docId: number;
  title?: string;
  params?: Partial<SlideGenerateParams>;
  onClose: () => void;
  onComplete: (slideId: number) => void;
}

type PageState = Record<number, "RUNNING" | "OK" | "FAILED">;

/**
 * 演示文稿生成面板 — SSE 进度(大纲 → 逐页点亮) + 失败页重试 + 完成打开播放器。
 * 30s 冷却在调用方按钮(page.tsx)控制; 本组件负责取消(AbortController)。
 */
export function SlideGeneratePanel({ docId, title, params, onClose, onComplete }: SlideGeneratePanelProps) {
  const [outline, setOutline] = useState<OutlinePageItem[]>([]);
  const [pageState, setPageState] = useState<PageState>({});
  const [phase, setPhase] = useState<"generating" | "done" | "error">("generating");
  const [slideId, setSlideId] = useState<number | null>(null);
  const [failedPages, setFailedPages] = useState<number[]>([]);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [retrying, setRetrying] = useState(false);
  const [previewSlideId, setPreviewSlideId] = useState<number | null>(null);
  const [elapsedSec, setElapsedSec] = useState(0);
  const lastPageAtRef = useRef(Date.now());
  const abortRef = useRef<AbortController | null>(null);
  const modalRef = useRef<HTMLDivElement>(null);
  const genParamsRef = useRef<Partial<SlideGenerateParams>>({ ...params });
  // 标题走 ref: 生成期间父组件刷新会话元数据导致 title 变化时, 不重启生成(重启会无声中断当前流)
  const titleRef = useRef(title);
  titleRef.current = title;

  useEffect(() => {
    // React 18 double-mount 安全: cleanup 不 abort(否则 Strict Mode 首挂载请求被误杀),
    // 改用 cancelled 标志跳过过期回调; 用户"取消/关闭"按钮仍显式 abort(真实意图取消)
    let cancelled = false;
    const onOutline = (slideId: number, pages: OutlinePageItem[]) => {
      if (cancelled) return;
      if (slideId > 0) setSlideId(slideId);
      setOutline(pages);
      setPageState(() => {
        const next: PageState = {};
        for (const p of pages) next[p.no] = "RUNNING";
        return next;
      });
    };
    const onPage = (evt: { no: number; status: "OK" | "FAILED" }) => {
      if (cancelled) return;
      lastPageAtRef.current = Date.now();
      setPageState((prev) => ({ ...prev, [evt.no]: evt.status }));
    };
    const onDone = (result: { slideId: number; failedPages: number[] }) => {
      if (cancelled) return;
      setSlideId(result.slideId);
      setFailedPages(result.failedPages ?? []);
      setPhase("done");
    };
    const onError = (msg: string) => {
      if (cancelled) return;
      setErrorMsg(msg);
      setPhase("error");
    };
    const abort = generateSlideStream(
      { docId, title: titleRef.current, ...genParamsRef.current },
      { onOutline, onPage, onDone, onError },
    );
    abortRef.current = abort;
    return () => { cancelled = true; };
  }, [docId]);

  useEffect(() => {
    if (phase !== "generating") return;
    const timer = setInterval(() => {
      setElapsedSec(Math.floor((Date.now() - lastPageAtRef.current) / 1000));
    }, 1000);
    return () => clearInterval(timer);
  }, [phase]);

  const idleSeconds = elapsedSec;
  const slowGenerating =
    phase === "generating" &&
    idleSeconds > 90 &&
    Object.values(pageState).filter((s) => s === "OK").length === 0 &&
    outline.length > 0;

  const cancel = useCallback(() => {
    abortRef.current?.abort();
    onClose();
  }, [onClose]);

  useModalAccessibility(modalRef, cancel);

  const retry = useCallback(async () => {
    if (!slideId) return;
    setRetrying(true);
    try {
      const result = await retrySlideFailedPages(slideId, genParamsRef.current);
      setFailedPages(result.failedPages ?? []);
      if ((result.failedPages ?? []).length === 0) {
        setPhase("done");
      }
    } catch (e) {
      setErrorMsg(e instanceof Error ? e.message : "重试失败");
    } finally {
      setRetrying(false);
    }
  }, [slideId]);

  const okCount = Object.values(pageState).filter((s) => s === "OK").length;
  const failCount = Object.values(pageState).filter((s) => s === "FAILED").length;
  const total = outline.length;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 backdrop-blur-[2px]" role="dialog" aria-modal="true">
      <div
        ref={modalRef}
        tabIndex={-1}
        className="w-full max-w-lg rounded-2xl border border-border/40 bg-card p-5 shadow-lg outline-none animate-card-enter"
      >
        {/* 标题栏: 品牌衬线标题 */}
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <Presentation className="h-4 w-4 text-primary" />
            <h3 className="font-brand-heading text-base font-semibold">生成讲解演示文稿</h3>
          </div>
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={cancel} aria-label="关闭">
            <X className="h-4 w-4" />
          </Button>
        </div>
        {title && <p className="mt-0.5 truncate text-xs text-muted-foreground">{title}</p>}

        {/* 状态区 */}
        <div className="mt-4">
          {/* 生成进度细条(赤陶填充) */}
          {total > 0 && (
            <div className="mb-3 h-1 overflow-hidden rounded-full bg-primary/15" role="progressbar" aria-valuemin={0} aria-valuemax={total} aria-valuenow={okCount + failCount}>
              <div
                className="h-full w-full rounded-full bg-primary transition-transform duration-300 ease-out"
                style={{ transform: `scaleX(${(okCount + failCount) / total})`, transformOrigin: "left" }}
              />
            </div>
          )}
          {phase === "generating" && (
            <div className="flex items-center gap-2 text-xs text-muted-foreground">
              <Loader2 className="h-3.5 w-3.5 animate-spin text-primary" />
              <span className="tabular-nums">{total > 0 ? `已生成 ${okCount + failCount} / ${total} 页，继续生成中…` : "正在规划文稿结构…"}</span>
              {idleSeconds > 0 && <span className="tabular-nums text-muted-foreground/70">已等 {idleSeconds}s</span>}
            </div>
          )}
          {slowGenerating && (
            <p className="mt-1.5 text-[11px] text-amber-600 dark:text-amber-400">
              生成似乎较慢（已等 {idleSeconds}s 无新页），可继续等待或取消后重试
            </p>
          )}
          {phase === "done" && (
            <div className="flex items-center gap-2 text-xs text-lime-600 dark:text-lime-500">
              <CheckCircle2 className="h-3.5 w-3.5" />
              <span className="tabular-nums">
                生成完成：{total} 页{okCount > 0 ? `（成功 ${okCount}）` : ""}
                {failCount > 0 ? `（失败 ${failCount}）` : ""}
              </span>
            </div>
          )}
          {phase === "error" && (
            <div className="flex items-center gap-2 text-xs text-destructive">
              <XCircle className="h-3.5 w-3.5" />
              <span>{errorMsg ?? "生成失败"}</span>
            </div>
          )}

          {/* 分镜卡: 每页一张暖底卡片, 序号衬线赤陶, 当前页 shimmer 进度 */}
          {outline.length > 0 && (
            <div className="mt-3 grid max-h-56 grid-cols-1 gap-1.5 overflow-y-auto pr-1">
              {outline.map((p) => {
                const st = pageState[p.no];
                // OK 页可直接点击预览: 生成中流式查看 — 第一页生成完即可进入播放器, 后续页持续点亮
                const clickable = st === "OK" && slideId != null;
                return (
                  <div
                    key={p.no}
                    role={clickable ? "button" : undefined}
                    tabIndex={clickable ? 0 : undefined}
                    onClick={clickable ? () => setPreviewSlideId(slideId) : undefined}
                    onKeyDown={clickable ? (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); setPreviewSlideId(slideId); } } : undefined}
                    title={clickable ? "点击预览本页" : undefined}
                    className={`flex items-center gap-2.5 rounded-xl border border-border/40 bg-card/70 px-3 py-2 transition-[transform,background-color,border-color] duration-150 active:scale-[0.98] ${
                      clickable ? "cursor-pointer hover:bg-accent/60" : "hover:bg-accent/40"
                    }`}
                  >
                    <span className="w-6 shrink-0 text-center font-brand-heading text-sm font-semibold tabular-nums text-primary">{p.no}</span>
                    <span className="min-w-0 flex-1 truncate text-sm">{p.title}</span>
                    {st === "RUNNING" && (
                      <span className="flex shrink-0 items-center gap-2 text-[11px] text-muted-foreground">
                        <span className="relative h-1 w-14 overflow-hidden rounded-full bg-primary/15">
                          <span className="absolute inset-y-0 w-1/2 animate-[shimmer_1.5s_ease-in-out_infinite] rounded-full bg-primary/40" />
                        </span>
                        生成中
                      </span>
                    )}
                    {st === "OK" && (
                      <span className="flex shrink-0 items-center gap-1 text-[11px] text-lime-600 dark:text-lime-500">
                        <CheckCircle2 className="h-3.5 w-3.5" /> 已完成
                      </span>
                    )}
                    {st === "FAILED" && (
                      <span className="flex shrink-0 items-center gap-1 text-[11px] text-destructive">
                        <XCircle className="h-3.5 w-3.5" /> 失败
                      </span>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </div>

        {/* 操作区 */}
        <div className="mt-4 flex items-center justify-end gap-2">
          {phase === "done" && slideId && (
            <>
              {failedPages.length > 0 && (
                <Button variant="outline" size="sm" className="max-md:h-11" onClick={retry} disabled={retrying}>
                  <RotateCcw className={`mr-1 h-3.5 w-3.5 ${retrying ? "animate-spin" : ""}`} />
                  重试失败页
                </Button>
              )}
              <Button size="sm" className="max-md:h-11" onClick={() => onComplete(slideId)}>
                <Play className="mr-1 h-3.5 w-3.5" /> 打开播放器
              </Button>
            </>
          )}
          {phase === "error" && (
            <Button variant="outline" size="sm" className="max-md:h-11" onClick={cancel}>
              关闭
            </Button>
          )}
          {phase === "generating" && (
            <>
              <Button variant="outline" size="sm" className="max-md:h-11" onClick={cancel}>
                取消
              </Button>
              {/* P2: 首屏预览 — 已有成功页即可预览, 不用等全部生成完 */}
              {okCount > 0 && slideId && (
                <Button variant="secondary" size="sm" className="max-md:h-11" onClick={() => setPreviewSlideId(slideId)}>
                  <Play className="mr-1 h-3.5 w-3.5" /> 预览已生成页({okCount})
                </Button>
              )}
            </>
          )}
        </div>
      </div>
      {/* 预览播放器(生成中也可打开, 浏览已生成页) */}
      {previewSlideId && (
        <SlideViewModal
          slideId={previewSlideId}
          title="预览演示文稿"
          onClose={() => setPreviewSlideId(null)}
        />
      )}
    </div>
  );
}

/**
 * 演示文稿播放器模态容器 — 移动端全屏播放, 桌面端居中弹窗。
 * 关闭走 SlideView 工具栏内关闭按钮(onClose 传入), 不放绝对定位 X:
 * 绝对定位按钮会压在工具栏右上角(全屏/关闭)上造成重叠(2026-08-07 用户反馈)。
 */
export function SlideViewModal({ slideId, title, onClose }: { slideId: number; title?: string; onClose: () => void }) {
  const modalRef = useRef<HTMLDivElement>(null);
  useModalAccessibility(modalRef, onClose);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-0 backdrop-blur-[2px] md:p-6" role="dialog" aria-modal="true">
      <div
        ref={modalRef}
        tabIndex={-1}
        className="relative flex h-full w-full max-w-5xl flex-col overflow-hidden rounded-none border-0 bg-background shadow-lg outline-none animate-card-enter md:h-[92vh] md:rounded-2xl md:border md:border-border/40"
      >
        <SlideViewInner slideId={slideId} title={title} onClose={onClose} />
      </div>
    </div>
  );
}

function SlideViewInner(props: { slideId: number; title?: string; onClose?: () => void }) {
  return (
    <div className="h-full min-h-[60vh]">
      <SlideView {...props} />
    </div>
  );
}
