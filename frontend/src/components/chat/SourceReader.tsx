"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import Link from "next/link";
import { ArrowLeft, FileText, Loader2, RefreshCw } from "lucide-react";
import { getDocumentOutline, listSessions } from "@/lib/api";
import { cn } from "@/lib/utils";
import { StateBlock } from "@/components/ui/state-block";
import {
  classifySourceError,
  fetchDocumentChunks,
  findChunk,
  isOutlineMissingError,
  locateSection,
  resolveDocId,
  type SectionLocation,
  type SourceChunk,
  type SourceTarget,
} from "@/lib/source";

interface SourceReaderProps {
  /** 解析失败时为 null，渲染「链接无效」态（不会默认成 chunk 0） */
  target: SourceTarget | null;
}

type OutlineState = "ok" | "missing" | "error";

type ViewState =
  | { status: "loading" }
  | { status: "doc-missing" }
  | { status: "chunk-missing"; docId: number; chunkIndex: number; total: number }
  | { status: "error"; kind: "network" | "forbidden"; message: string }
  | {
      status: "ready";
      docId: number;
      chunkIndex: number;
      total: number;
      target: SourceChunk;
      prev: SourceChunk | null;
      next: SourceChunk | null;
      section: SectionLocation | null;
      outlineState: OutlineState;
    };

const HOME_HREF = "/";

export function SourceReader({ target }: SourceReaderProps) {
  const documentId = target?.documentId ?? null;
  const chunkIndex = target?.chunkIndex ?? null;
  const [state, setState] = useState<ViewState>({ status: "loading" });
  // 每次加载递增；只有最新一次的结果允许写入视图（StrictMode 双挂载 / 重试竞态安全）
  const seqRef = useRef(0);
  const targetRef = useRef<HTMLElement | null>(null);

  const load = useCallback(async () => {
    if (documentId == null || chunkIndex == null) return;
    const seq = ++seqRef.current;
    setState({ status: "loading" });
    try {
      const sessions = await listSessions();
      if (seq !== seqRef.current) return;
      const docId = resolveDocId(sessions, documentId);
      if (docId == null) {
        setState({ status: "doc-missing" });
        return;
      }

      // 只读：outline GET 仅查询已存在的大纲（未生成时抛「尚未生成」），不会触发 AI 生成
      const [chunks, outlineResult] = await Promise.all([
        fetchDocumentChunks(docId),
        getDocumentOutline(docId).then(
          (outline) => ({ ok: true as const, outline }),
          (error: unknown) => ({ ok: false as const, error }),
        ),
      ]);
      if (seq !== seqRef.current) return;

      const sorted = [...chunks]
        .filter((c) => typeof c.chunkIndex === "number")
        .sort((a, b) => a.chunkIndex - b.chunkIndex);
      const position = sorted.findIndex((c) => c.chunkIndex === chunkIndex);
      const found = findChunk(sorted, chunkIndex);
      if (!found || position < 0) {
        setState({ status: "chunk-missing", docId, chunkIndex, total: sorted.length });
        return;
      }

      let section: SectionLocation | null = null;
      let outlineState: OutlineState = "ok";
      if (outlineResult.ok) {
        section = locateSection(outlineResult.outline.outline?.sections, chunkIndex);
      } else if (isOutlineMissingError(outlineResult.error)) {
        outlineState = "missing";
      } else {
        outlineState = "error";
      }

      setState({
        status: "ready",
        docId,
        chunkIndex,
        total: sorted.length,
        target: found,
        prev: position > 0 ? sorted[position - 1] : null,
        next: position < sorted.length - 1 ? sorted[position + 1] : null,
        section,
        outlineState,
      });
    } catch (error) {
      if (seq !== seqRef.current) return;
      const { kind, message } = classifySourceError(error);
      setState({ status: "error", kind, message });
    }
  }, [documentId, chunkIndex]);

  useEffect(() => {
    void load();
  }, [load]);

  // 命中切片滚动到视口中央；jsdom 无 scrollIntoView，需守卫
  const readyKey = state.status === "ready" ? `${state.docId}:${state.chunkIndex}` : null;
  useEffect(() => {
    if (!readyKey) return;
    targetRef.current?.scrollIntoView?.({ block: "center" });
  }, [readyKey]);

  // 文档已解析出 docId 时返回大纲（/?doc=ID&step=1），否则回首页
  const knownDocId = state.status === "ready" || state.status === "chunk-missing" ? state.docId : null;
  const backHref = knownDocId != null ? `/?doc=${knownDocId}&step=1` : HOME_HREF;
  const backLabel = knownDocId != null ? "返回大纲" : "返回首页";

  return (
    <div className="flex-1 min-h-0 overflow-y-auto">
      <div className="mx-auto w-full max-w-2xl space-y-4 px-6 py-6">
        <Link
          href={backHref}
          className="inline-flex min-h-[44px] items-center gap-1.5 rounded-md px-2 text-xs font-medium text-primary hover:bg-primary/10 transition-colors"
        >
          <ArrowLeft className="h-3.5 w-3.5" />
          {backLabel}
        </Link>

        {target == null && (
          <EmptyWithLink
            title="引用链接无效"
            description="缺少或格式错误的文档编号 / 段落编号。请回到对话，重新点击引用角标。"
            href={HOME_HREF}
            cta="返回首页"
          />
        )}

        {target != null && state.status === "loading" && (
          <div className="flex items-center justify-center gap-2 py-16 text-xs text-muted-foreground/70" role="status">
            <Loader2 className="h-4 w-4 animate-spin" />
            正在加载原文…
          </div>
        )}

        {target != null && state.status === "doc-missing" && (
          <EmptyWithLink
            title="未找到来源文档"
            description="该文档可能已被删除或归档，或不在你的学习列表中。"
            href={HOME_HREF}
            cta="返回首页"
          />
        )}

        {target != null && state.status === "chunk-missing" && (
          <EmptyWithLink
            title="未找到该引用片段"
            description={`第 ${state.chunkIndex} 段不在当前文档中（共 ${state.total} 段）。文档可能已重新处理，引用已失效。`}
            href={`/?doc=${state.docId}&step=1`}
            cta="返回大纲"
          />
        )}

        {target != null && state.status === "error" && (
          <div className="space-y-3">
            <StateBlock
              variant="error"
              title={state.kind === "forbidden" ? "无权查看该来源" : "原文加载失败"}
              description={state.message}
              onRetry={state.kind === "network" ? () => void load() : undefined}
            />
            {state.kind === "forbidden" && (
              <div className="flex justify-center">
                <Link href={HOME_HREF} className="text-xs font-medium text-primary hover:underline">返回首页</Link>
              </div>
            )}
          </div>
        )}

        {target != null && state.status === "ready" && (
          <article className="space-y-3" aria-label="引用原文">
            <header className="space-y-1">
              <p className="flex items-center gap-1.5 text-[11px] text-muted-foreground/70">
                <FileText className="h-3 w-3 shrink-0" />
                <span>第 {state.chunkIndex} 段 · 共 {state.total} 段</span>
              </p>
              <SectionBreadcrumb state={state} onRetryOutline={() => void load()} />
            </header>

            {state.prev && <ContextChunk chunk={state.prev} />}
            <TargetChunk chunk={state.target} innerRef={targetRef} />
            {state.next && <ContextChunk chunk={state.next} />}
          </article>
        )}
      </div>
    </div>
  );
}

function SectionBreadcrumb({
  state,
  onRetryOutline,
}: {
  state: Extract<ViewState, { status: "ready" }>;
  onRetryOutline: () => void;
}) {
  if (state.outlineState === "missing") {
    return <p className="text-xs text-muted-foreground/60">该文档尚未生成大纲，无法定位章节。</p>;
  }
  if (state.outlineState === "error") {
    return (
      <p className="flex items-center gap-2 text-xs text-muted-foreground/60">
        章节信息加载失败
        <button
          type="button"
          onClick={onRetryOutline}
          className="inline-flex min-h-[32px] items-center gap-1 rounded px-1.5 py-1 font-medium text-primary hover:bg-primary/10 transition-colors"
        >
          <RefreshCw className="h-3 w-3" />
          重试
        </button>
      </p>
    );
  }
  if (!state.section) {
    return <p className="text-xs text-muted-foreground/60">该片段未落在任何章节内。</p>;
  }
  return (
    <p className="text-xs font-medium text-foreground/80 break-words">
      {state.section.titles.join(" › ")}
    </p>
  );
}

function TargetChunk({
  chunk,
  innerRef,
}: {
  chunk: SourceChunk;
  innerRef: React.RefObject<HTMLElement | null>;
}) {
  return (
    <section
      ref={innerRef}
      id="source-target"
      data-chunk-index={chunk.chunkIndex}
      aria-current="true"
      className={cn(
        "rounded-xl border border-primary/40 bg-primary/5 px-4 py-3 shadow-sm",
        "ring-2 ring-primary/20",
      )}
    >
      <p className="mb-2 text-[11px] font-medium text-primary">引用段落 #{chunk.chunkIndex}</p>
      <p className="whitespace-pre-wrap break-words text-sm leading-relaxed text-foreground">{chunk.content}</p>
    </section>
  );
}

function ContextChunk({ chunk }: { chunk: SourceChunk }) {
  return (
    <section
      data-chunk-index={chunk.chunkIndex}
      className="rounded-xl border border-border/50 bg-background/40 px-4 py-2.5 opacity-70"
    >
      <p className="mb-1 text-[11px] text-muted-foreground/70">段落 #{chunk.chunkIndex}</p>
      <p className="line-clamp-6 whitespace-pre-wrap break-words text-xs leading-relaxed text-muted-foreground">
        {chunk.content}
      </p>
    </section>
  );
}

function EmptyWithLink({
  title,
  description,
  href,
  cta,
}: {
  title: string;
  description: string;
  href: string;
  cta: string;
}) {
  return (
    <div className="space-y-3">
      <StateBlock variant="empty" title={title} description={description} />
      <div className="flex justify-center">
        <Link
          href={href}
          className="inline-flex min-h-[44px] items-center rounded-xl border border-border px-4 text-xs font-medium text-foreground/80 hover:bg-muted transition-colors"
        >
          {cta}
        </Link>
      </div>
    </div>
  );
}
