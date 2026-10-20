"use client";

import { useState, useCallback, useRef, memo } from "react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import remarkMath from "remark-math";
import rehypeHighlight from "rehype-highlight";
import rehypeKatex from "rehype-katex";
import { cn } from "@/lib/utils";
import { Skeleton } from "@/components/ui/skeleton";
import { preprocessLatex } from "@/lib/latex";
import { Button } from "@/components/ui/button";
import { toast } from "sonner";
import { createFlowNote, markChatHelpful } from "@/lib/api";
import { ChevronDown, ChevronUp, FileText, Copy, Check, RefreshCw, AlertCircle, ThumbsUp, ThumbsDown, BookmarkPlus, Loader2, CheckCircle2 } from "lucide-react";
import { FollowUpChips } from "./FollowUpChips";
import { ToolActivityList } from "./ToolActivityList";
import { ConfirmActionCard } from "./ConfirmActionCard";
import { ActionCard } from "./ActionCard";
import { ClarifyPart } from "./ClarifyPart";
import { DrillPart } from "./DrillPart";
import { renderWithCitations } from "./citation-utils";
import { MermaidDiagram } from "@/components/MermaidDiagram";
import { hasTrustworthyScore } from "@/lib/source";

export interface SourceRef {
  index: number;
  documentId: string;
  chunkIndex: number;
  content: string;
  score: number;
  /** 检索模式；lexical_fallback 时 score 仅为占位值，不得展示为相关度 */
  retrievalMode?: string | null;
}

export interface PartData {
  type: string;
  data: Record<string, unknown>;
}

export interface MessageData {
  id?: string;
  role: "user" | "assistant";
  content: string;
  sources?: SourceRef[];
  loading?: boolean;
  error?: boolean;
  stopped?: boolean;
  chatHistoryId?: number;
  activity?: { kind: string; title: string; status: string; detail?: string };
  followUps?: string[];
  parts?: PartData[];
  path?: string;
  latencyMs?: number;
  toolSteps?: Array<{ toolName: string; title: string; status: "running" | "done"; detail?: string }>;
}

interface DrillPartItem {
  id: number;
  quizType: string;
  options?: string[];
  question?: string;
}

/** 从 React children 递归提取纯文本（用于 mermaid 代码块取源码） */
function extractText(node: unknown): string {
  if (typeof node === "string") return node;
  if (Array.isArray(node)) return node.map(extractText).join("");
  if (node && typeof node === "object" && "props" in node) return extractText((node as { props: { children?: unknown } }).props.children);
  return "";
}

function extractLanguage(child: unknown): string | undefined {
  if (!child || typeof child !== "object" || !("props" in child)) return undefined;
  const className = (child as { props?: { className?: string } }).props?.className;
  if (!className) return undefined;
  const match = className.match(/language-([\w+-]+)/);
  if (match) return match[1];
  return className.replace(/^(language-|lang-)/, "") || undefined;
}

/** 代码块组件 — rehype-highlight 语法高亮 + 复制按钮 */
function CodeBlock({ children, language }: { children: React.ReactNode; language?: string }) {
  const [copied, setCopied] = useState(false);
  const preRef = useRef<HTMLPreElement>(null);

  const handleCopy = useCallback(async () => {
    const text = preRef.current?.textContent || "";
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      // Fallback for HTTP / insecure contexts
      const textarea = document.createElement("textarea");
      textarea.value = text;
      textarea.style.position = "fixed";
      textarea.style.opacity = "0";
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand("copy");
      document.body.removeChild(textarea);
    }
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  }, []);

  return (
    <div className="group relative my-2">
      <div className="flex items-center justify-between rounded-t-xl bg-zinc-800 dark:bg-zinc-800 px-4 py-1.5">
        <span className="text-[11px] text-zinc-400 font-mono">
          {language || "code"}
        </span>
        <Button
          variant="ghost"
          size="icon"
          className="min-w-[44px] min-h-[44px] rounded-md hover:bg-zinc-700"
          onClick={handleCopy}
        >
          {copied ? (
            <Check className="h-3 w-3 text-emerald-400" />
          ) : (
            <Copy className="h-3 w-3 text-zinc-400" />
          )}
        </Button>
      </div>
      <pre
        ref={preRef}
        className="overflow-x-auto rounded-b-xl bg-zinc-950 dark:bg-zinc-900 px-4 py-3 text-xs"
      >
        {children}
      </pre>
    </div>
  );
}

function scoreLabel(score: number): string {
  if (score >= 0.9) return "高度相关";
  if (score >= 0.75) return "相关";
  return "部分相关";
}

/** 从 sources 聚合置信度（仅统计可信 score；降级结果不参与） */
function overallConfidence(sources?: SourceRef[]): { label: string; color: string; level: "high" | "medium" | "low" } | null {
  const scored = sources?.filter(hasTrustworthyScore) ?? [];
  if (scored.length === 0) return null;
  const max = Math.max(...scored.map((s) => s.score));
  const avg = scored.reduce((a, b) => a + b.score, 0) / scored.length;
  if (max >= 0.85 && avg >= 0.75) return { label: "依据充分", color: "text-emerald-600 bg-emerald-50 dark:text-emerald-400 dark:bg-emerald-950/30", level: "high" };
  if (max >= 0.75) return { label: "依据一般", color: "text-amber-600 bg-amber-50 dark:text-amber-400 dark:bg-amber-950/30", level: "medium" };
  return { label: "依据不足", color: "text-slate-500 bg-slate-100 dark:text-slate-400 dark:bg-slate-900/30", level: "low" };
}

export const MessageBubble = memo(function MessageBubble({ message, onRetry, docId, isLast, onFollowUp, onConfirmAction, onCancelAction, onClarifySelect }: { message: MessageData & { confirmState?: string; confirmResult?: string }; onRetry?: () => void; docId?: number | null; isLast?: boolean; onFollowUp?: (q: string) => void; onConfirmAction?: (actionId: string, msgId: string) => void; onCancelAction?: (msgId: string) => void; onClarifySelect?: (option: string) => void }) {
  const isUser = message.role === "user";
  const [sourcesExpanded, setSourcesExpanded] = useState(false);
  const expandSources = useCallback(() => setSourcesExpanded(true), []);
  const [feedback, setFeedback] = useState<number | null>(null);
  const [showReasonInput, setShowReasonInput] = useState(false);
  const [reasonText, setReasonText] = useState("");
  const [saving, setSaving] = useState(false);
  const isLoading = message.loading === true && (!message.content || message.stopped);
  const isError = message.error === true;
  const confidence = overallConfidence(message.sources);

  const handleFeedback = async (isHelpful: number) => {
    if (feedback !== null || !message.chatHistoryId) return;
    if (isHelpful === 0) {
      // 负面反馈先展示原因输入
      setShowReasonInput(true);
      return;
    }
    setFeedback(isHelpful);
    try {
      await markChatHelpful(message.chatHistoryId, isHelpful);
      toast.success("感谢反馈");
    } catch {
      setFeedback(null);
    }
  };

  const submitNegativeFeedback = async () => {
    if (!message.chatHistoryId) return;
    setFeedback(0);
    setShowReasonInput(false);
    try {
      await markChatHelpful(message.chatHistoryId, 0, reasonText.trim() || undefined);
      toast.success("感谢反馈，我们会改进");
    } catch {
      setFeedback(null);
    }
  };

  const handleSaveToNotes = async () => {
    if (saving) return;
    if (!docId) {
      toast.info("请先选择文档后再保存笔记");
      return;
    }
    setSaving(true);
    try {
      const title = message.content.slice(0, 50).replace(/\n/g, " ");
      await createFlowNote({
        docId,
        category: "KEY_POINT",
        title: title || "对话要点",
        content: message.content,
      });
      toast.success("已保存为学习日志");
    } catch {
      toast.error("保存失败");
    }
    setSaving(false);
  };

  if (isUser) {
    return (
      <div className="flex justify-end px-6 py-3 animate-in fade-in slide-in-from-bottom-1 duration-200">
        <div className="max-w-[85%] bg-primary/10 rounded-2xl rounded-br-md px-4 py-2.5">
          <div className="prose prose-sm dark:prose-invert max-w-none text-sm leading-relaxed break-words">
            <ReactMarkdown
              remarkPlugins={[remarkGfm, remarkMath]}
              rehypePlugins={[rehypeHighlight, rehypeKatex]}
              components={{
                pre: ({ children }) => {
                  const child = children as { props?: { className?: string; children?: unknown } } | undefined;
                  const lang = extractLanguage(child);
                  if (lang === "mermaid") return <MermaidDiagram code={extractText(child?.props?.children)} />;
                  return <CodeBlock language={lang}>{children}</CodeBlock>;
                },
                code: ({ children, className, ...props }) => {
                  if (className?.includes("language-") || className?.includes("hljs")) return <code className={className} {...props}>{children}</code>;
                  return <code className="rounded-md bg-primary/15 px-1.5 py-0.5 text-[13px] font-mono" {...props}>{children}</code>;
                },
                p: ({ children }) => <p className="my-1 leading-relaxed">{children}</p>,
                ul: ({ children }) => <ul className="list-disc pl-5 my-1 space-y-0.5">{children}</ul>,
                ol: ({ children }) => <ol className="list-decimal pl-5 my-1 space-y-0.5">{children}</ol>,
              }}
            >
              {preprocessLatex(message.content)}
            </ReactMarkdown>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="flex gap-3 px-6 py-4 bg-muted/20 animate-in fade-in slide-in-from-bottom-1 duration-200">
      {/* Avatar */}
      <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-gradient-to-br from-primary to-[oklch(0.45_0.12_45)] text-primary-foreground shadow-sm">
        {isError ? <AlertCircle className="h-3.5 w-3.5" /> : <span className="font-brand text-[13px] font-bold leading-none">M</span>}
      </div>

      {/* Content */}
      <div className="flex-1 min-w-0 space-y-2">
        {isLoading ? (
          <div className="space-y-2 py-1">
            {message.activity && (
              <div className="flex items-center gap-1.5 text-[11px] text-muted-foreground/60">
                {message.activity.status === "running" ? (
                  <Loader2 className="h-3 w-3 animate-spin" />
                ) : (
                  <CheckCircle2 className="h-3 w-3 text-lime-500" />
                )}
                <span>{message.activity.title}</span>
                {message.activity.detail && <span className="text-muted-foreground/40">· {message.activity.detail}</span>}
              </div>
            )}
            <Skeleton className="h-4 w-3/4 rounded-md" />
            <Skeleton className="h-4 w-1/2 rounded-md" />
            <Skeleton className="h-4 w-2/3 rounded-md" />
            {!message.activity && <p className="text-[11px] text-muted-foreground/50 pt-1">AI 正在思考...</p>}
          </div>
        ) : (
          <>
            {/* Tool execution steps */}
            {message.toolSteps && message.toolSteps.length > 0 && (
              <ToolActivityList steps={message.toolSteps} />
            )}
            {/* Confirm action card */}
            {message.parts?.filter((p) => p.type === "confirm_action").map((p, i) => (
              <ConfirmActionCard
                key={i}
                actionId={p.data.actionId as string}
                toolName={p.data.toolName as string}
                description={p.data.description as string}
                confirming={message.confirmState === "confirming"}
                confirmed={message.confirmState === "confirmed"}
                cancelled={message.confirmState === "cancelled"}
                result={message.confirmResult}
                onConfirm={(actionId) => onConfirmAction?.(actionId, message.id || "")}
                onCancel={() => onCancelAction?.(message.id || "")}
              />
            ))}
            {/* Clarify part — 澄清轮可点击选项 */}
            {message.parts?.filter((p) => p.type === "clarify").map((p, i) => (
              <ClarifyPart
                key={i}
                question={p.data.question as string}
                options={p.data.options as string[]}
                onSelect={(option) => onClarifySelect?.(option)}
              />
            ))}
            {/* DRILL part — 内嵌答题（测验/闪卡） */}
            {message.parts?.filter((p) => p.type === "drill").map((p, i) => (
              <DrillPart
                key={i}
                type={(p.data.type as string) === "flashcard" ? "flashcard" : "quiz"}
                items={p.data.items ? (p.data.items as DrillPartItem[]) : []}
              />
            ))}
            {/* Action result / navigation card */}
            {message.parts?.filter((p) => p.type === "action_result").map((p, i) => {
              const result = p.data.result as string | undefined;
              if (!result) return null;
              try {
                const parsed = JSON.parse(result);
                if (parsed.action) return <ActionCard key={i} action={parsed.action} targetId={parsed.targetId} docId={docId} />;
              } catch { /* not a navigation action */ }
              return null;
            })}
            {/* Markdown content */}
            <div className="prose prose-sm dark:prose-invert max-w-none text-sm leading-relaxed break-words">
              <ReactMarkdown
                remarkPlugins={[remarkGfm, remarkMath]}
                rehypePlugins={[rehypeHighlight, rehypeKatex]}
                components={{
                  pre: ({ children }) => {
                    const child = children as { props?: { className?: string; children?: unknown } } | undefined;
                    const lang = extractLanguage(child);
                    if (lang === "mermaid") return <MermaidDiagram code={extractText(child?.props?.children)} />;
                    return <CodeBlock language={lang}>{children}</CodeBlock>;
                  },
                  code: ({ children, className, ...props }) => {
                    // Block code (inside pre) — 保留 className，让 rehype-highlight 生效
                    if (className?.includes("language-") || className?.includes("hljs")) {
                      return <code className={className} {...props}>{children}</code>;
                    }
                    // Inline code
                    return (
                      <code className="rounded-md bg-muted px-1.5 py-0.5 text-[13px] font-mono" {...props}>
                        {children}
                      </code>
                    );
                  },
                  ul: ({ children }) => (
                    <ul className="list-disc pl-5 my-1.5 space-y-0.5">{children}</ul>
                  ),
                  ol: ({ children }) => (
                    <ol className="list-decimal pl-5 my-1.5 space-y-0.5">{children}</ol>
                  ),
                  p: ({ children }) => (
                    <p className="my-1.5 leading-relaxed">{renderWithCitations(children, message.sources, expandSources)}</p>
                  ),
                  li: ({ children }) => (
                    <li>{renderWithCitations(children, message.sources, expandSources)}</li>
                  ),
                  strong: ({ children }) => (
                    <strong className="font-semibold text-foreground">{renderWithCitations(children, message.sources, expandSources)}</strong>
                  ),
                  em: ({ children }) => (
                    <em>{renderWithCitations(children, message.sources, expandSources)}</em>
                  ),
                  blockquote: ({ children }) => (
                    <blockquote className="border-l-2 border-primary/30 pl-4 my-2 italic text-muted-foreground">
                      {children}
                    </blockquote>
                  ),
                }}
              >
                {preprocessLatex(message.content)}
              </ReactMarkdown>
            </div>

            {/* 流式呼吸光标 — 有内容且仍在生成时显示，回答"是在生成还是卡住了" */}
            {message.loading && message.content && (
              <span
                aria-hidden="true"
                className="ml-0.5 inline-block h-4 w-1.5 animate-pulse rounded-sm bg-primary/60 align-text-bottom"
              />
            )}

            {/* Stopped indicator */}
            {message.stopped && !isError && (
              <div className="flex items-center gap-1.5 text-[11px] text-muted-foreground/50 mt-1">
                <span>⏹</span>
                <span>回答已中断</span>
              </div>
            )}

            {/* Error state — retry button */}
            {isError && onRetry && (
              <Button
                variant="outline"
                size="sm"
                className="rounded-lg text-xs gap-1.5 h-7 mt-1"
                onClick={onRetry}
              >
                <RefreshCw className="h-3 w-3" />
                重新生成
              </Button>
            )}

            {/* Action buttons (AI only, not loading/streaming, not error) */}
            {!isUser && !isLoading && !isError && !message.loading && message.content && !message.stopped && (
              <div className="flex items-center gap-1 pt-1">
                <button
                  type="button"
                  onClick={handleSaveToNotes}
                  disabled={saving}
                  className="inline-flex items-center gap-1 px-2.5 py-1.5 min-h-[44px] rounded-md text-[11px] text-muted-foreground/50 active:text-foreground active:bg-muted/50 hover:text-foreground hover:bg-muted/50 transition-colors"
                  title="保存为学习日志"
                >
                  <BookmarkPlus className="h-3 w-3" />
                  {saving ? "保存中..." : "保存为笔记"}
                </button>
                {message.chatHistoryId && (
                  <>
                    <span className="text-muted-foreground/20">|</span>
                    <button
                      type="button"
                      onClick={() => handleFeedback(1)}
                      disabled={feedback !== null}
                      className={`inline-flex items-center gap-1 px-2 py-1.5 min-w-[44px] min-h-[44px] rounded-md text-[11px] transition-colors ${
                        feedback === 1 ? "text-emerald-500 bg-emerald-50 dark:bg-emerald-950/20" : "text-muted-foreground/50 active:text-emerald-500 hover:text-emerald-500 active:bg-emerald-50 hover:bg-emerald-50 dark:hover:bg-emerald-950/20"
                      }`}
                      title="有帮助"
                    >
                      <ThumbsUp className="h-3.5 w-3.5" />
                    </button>
                    <button
                      type="button"
                      onClick={() => handleFeedback(0)}
                      disabled={feedback !== null}
                      className={`inline-flex items-center gap-1 px-2 py-1.5 min-w-[44px] min-h-[44px] rounded-md text-[11px] transition-colors ${
                        feedback === 0 ? "text-destructive bg-destructive/10" : "text-muted-foreground/50 active:text-destructive hover:text-destructive active:bg-destructive/10 hover:bg-destructive/10"
                      }`}
                      title="无帮助"
                    >
                      <ThumbsDown className="h-3.5 w-3.5" />
                    </button>
                  </>
                )}
                {showReasonInput && (
                  <div className="mt-1 space-y-1.5">
                    <input
                      value={reasonText}
                      onChange={(e) => setReasonText(e.target.value)}
                      onKeyDown={(e) => { if (e.key === "Enter") submitNegativeFeedback(); if (e.key === "Escape") setShowReasonInput(false); }}
                      placeholder="告诉我们哪里不好..."
                      autoFocus
                      className="w-full max-w-[280px] text-[11px] bg-background border border-border rounded-lg px-2.5 py-2 min-h-[44px] outline-none focus:border-primary/50 transition-colors"
                    />
                    <div className="flex items-center gap-1.5">
                      <button
                        type="button"
                        onClick={submitNegativeFeedback}
                        className="text-[11px] px-3 py-2 min-h-[44px] rounded-lg bg-destructive/10 text-destructive hover:bg-destructive/20 active:bg-destructive/30 transition-colors"
                      >提交</button>
                      <button
                        type="button"
                        onClick={() => setShowReasonInput(false)}
                        className="text-[11px] px-3 py-2 min-h-[44px] rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-colors"
                      >取消</button>
                    </div>
                  </div>
                )}
              </div>
            )}

            {/* Confidence badge + Sources section (AI only) */}
            {!isUser && message.sources && message.sources.length > 0 && (
              <div className="pt-1 space-y-1.5">
                <div className="flex items-center gap-2">
                  <button
                    onClick={() => setSourcesExpanded((v) => !v)}
                    className="inline-flex items-center gap-1.5 text-[11px] text-muted-foreground/60 hover:text-muted-foreground transition-colors"
                  >
                    <FileText className="h-3 w-3" />
                    参考来源 ({message.sources.length})
                    {sourcesExpanded ? (
                      <ChevronUp className="h-3 w-3" />
                    ) : (
                      <ChevronDown className="h-3 w-3" />
                    )}
                  </button>
                  {confidence && (
                    <span className={cn(
                      "inline-flex items-center gap-1 px-1.5 py-0.5 rounded text-[10px] font-medium",
                      confidence.color
                    )}>
                      <span className={cn(
                        "block h-1.5 w-1.5 rounded-full",
                        confidence.level === "high" ? "bg-emerald-500" : confidence.level === "medium" ? "bg-amber-500" : "bg-slate-400"
                      )} />
                      {confidence.label}
                    </span>
                  )}
                </div>

                {sourcesExpanded && (
                  <div className="mt-2 space-y-1.5">
                    {message.sources.map((s) => (
                      <div
                        key={s.index}
                        className="rounded-lg border border-border/60 bg-background/60 px-3 py-2 text-xs"
                      >
                        <div className="flex items-center gap-2 mb-1">
                          <span className="font-medium text-foreground/80">
                            来源 {s.index}
                          </span>
                          {hasTrustworthyScore(s) ? (
                            <span className={cn(
                              "text-[11px]",
                              s.score >= 0.9 ? "text-emerald-500" : s.score >= 0.75 ? "text-amber-500" : "text-muted-foreground",
                            )}>
                              {scoreLabel(s.score)}
                            </span>
                          ) : (
                            <span className="text-[11px] text-muted-foreground">原文匹配</span>
                          )}
                        </div>
                        <p className="text-muted-foreground leading-relaxed line-clamp-3">
                          {s.content}
                        </p>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}

            {/* Follow-up suggestions (last AI message only) */}
            {!isUser && isLast && !isLoading && !isError && !message.stopped && message.followUps && message.followUps.length > 0 && onFollowUp && (
              <FollowUpChips suggestions={message.followUps} onSelect={onFollowUp} />
            )}
          </>
        )}
      </div>
    </div>
  );
});
