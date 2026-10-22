"use client";

import { useState, useRef, useCallback, useEffect, useMemo } from "react";

/** crypto.randomUUID polyfill for non-secure contexts (http://) */
function randomId(): string {
  try {
    return crypto.randomUUID();
  } catch {
    return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
      const r = (Math.random() * 16) | 0;
      return (c === "x" ? r : (r & 0x3) | 0x8).toString(16);
    });
  }
}
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { MessageBubble } from "./MessageBubble";
import type { MessageData, PartData, SourceRef } from "./MessageBubble";
import { ChatInput } from "./ChatInput";
import { ContextCard } from "./ContextCard";
import { chatStreamV2, confirmAction, chatHistory, listConversations, deleteConversation, renameConversation } from "@/lib/api";
import { parseSSEStream } from "@/lib/sse";
import { cn } from "@/lib/utils";
import { ArrowDown, Plus, Trash2, MessageSquare, Sparkles, Search, XIcon, Pencil, ChevronDown } from "lucide-react";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";

const ACTIVE_KEY = "active_chat_id";

interface Conversation {
  id: string;
  title: string;
  createdAt: string;
}

interface Message extends MessageData {
  id: string;
  error?: boolean;
  confirmState?: "confirming" | "confirmed" | "cancelled";
  confirmResult?: string;
}

interface ChatRoomProps {
  docUuid: string | null;
  docId: number | null;
  /** 学科空间模式：检索/工具作用域 = 学科全部文档，docUuid/docId 忽略 */
  subjectId?: number | null;
  activityType: string | null;
  contextHint: string | null;
}

export function ChatRoom({ docUuid, docId, subjectId = null, activityType, contextHint }: ChatRoomProps) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState("");
  const [loading, setLoading] = useState(false);
  const [historyLoading, setHistoryLoading] = useState(true);
  const [showScrollBtn, setShowScrollBtn] = useState(false);
  const [mode, setMode] = useState("EXPLAIN");
  const [sectionId, setSectionId] = useState<string | null>(null);

  // Windowed rendering — only render last N messages to keep DOM light
  const MAX_RENDERED = 100;
  const [visibleCount, setVisibleCount] = useState(MAX_RENDERED);
  const visibleMessages = useMemo(() => {
    if (messages.length <= visibleCount) return messages;
    return messages.slice(messages.length - visibleCount);
  }, [messages, visibleCount]);

  const [conversations, setConversations] = useState<Conversation[]>([]);
  const [activeId, setActiveId] = useState<string>("");
  // 学科模式会话恢复用独立 key，避免与文档模式串会话
  const activeKey = subjectId ? `active_chat_id_subject_${subjectId}` : ACTIVE_KEY;

  const abortRef = useRef<AbortController | null>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const bottomRef = useRef<HTMLDivElement>(null);
  const lastQuery = useRef<string>("");
  // 流式 token rAF 合帧缓冲 — 每帧最多一次 setState，长回答不因逐 token 重渲卡顿
  const pendingTokensRef = useRef("");
  const tokenFlushRafRef = useRef<number | null>(null);
  const titledRef = useRef(false); // 是否已用首条消息命名
  const activeIdRef = useRef(activeId);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameTitle, setRenameTitle] = useState("");
  const [convDropdownOpen, setConvDropdownOpen] = useState(false);
  useEffect(() => { activeIdRef.current = activeId; }, [activeId]);

  // Conversation search
  const [searchQuery, setSearchQuery] = useState("");
  const [debouncedQuery, setDebouncedQuery] = useState("");
  useEffect(() => {
    const t = setTimeout(() => setDebouncedQuery(searchQuery), 300);
    return () => clearTimeout(t);
  }, [searchQuery]);
  const filteredConversations = useMemo(() => {
    const q = debouncedQuery.trim().toLowerCase();
    if (!q) return conversations;
    return conversations.filter((c) => c.title.toLowerCase().includes(q));
  }, [conversations, debouncedQuery]);

  // 初始化 + docId/subjectId 变化时从后端加载会话列表
  useEffect(() => {
    // 立即清空消息，防止旧文档对话残留
    setMessages([]);
    setHistoryLoading(true);
    let cancelled = false;
    (async () => {
      try {
        const remote = await listConversations(docId ?? undefined, subjectId ?? undefined);
        if (cancelled) return;
        if (remote.length > 0) {
          const list: Conversation[] = remote.map((r) => ({
            id: r.sessionId,
            title: r.title,
            createdAt: r.createdAt,
          }));
          setConversations(list);
          // 恢复上次活跃会话，或选第一个
          const saved = localStorage.getItem(activeKey);
          const target = saved && list.some(c => c.id === saved) ? saved : list[0].id;
          setActiveId(target);
          return;
        }
      } catch (e) { console.warn("加载对话列表失败:", e); toast.error("对话列表加载失败，请刷新重试"); }
      if (cancelled) return;

      const newId = randomId();
      const c: Conversation = { id: newId, title: "新对话", createdAt: new Date().toISOString() };
      setConversations([c]);
      setActiveId(newId);
    })();
    return () => { cancelled = true; };
  }, [docId, subjectId, activeKey]);

  // 活跃会话变化 → 加载历史（带取消机制）
  useEffect(() => {
    if (!activeId) return;
    let cancelled = false;
    localStorage.setItem(activeKey, activeId);
    titledRef.current = false;
    setHistoryLoading(true);
    (async () => {
      try {
        const items = await chatHistory(activeId);
        if (cancelled) return;
        if (!Array.isArray(items)) { setHistoryLoading(false); return; }
        const msgs: Message[] = [];
        for (const h of [...items].reverse()) {
          msgs.push({ id: `q-${h.id}`, role: "user", content: h.query, chatHistoryId: h.id });
          msgs.push({ id: `a-${h.id}`, role: "assistant", content: h.response, chatHistoryId: h.id });
        }
        setMessages(msgs);
        setTimeout(() => scrollToBottom(false), 50);
      } catch { toast.error("加载对话历史失败"); }
      if (!cancelled) setHistoryLoading(false);
    })();
    return () => { cancelled = true; };
  }, [activeId, activeKey]);

  const handleNewConv = () => {
    const c: Conversation = {
      id: randomId(),
      title: "新对话",
      createdAt: new Date().toISOString(),
    };
    setConversations((prev) => [c, ...prev]);
    setActiveId(c.id);
    setMessages([]);
  };

  const handleDeleteConv = async (e: React.MouseEvent, id: string) => {
    e.stopPropagation();
    if (!await confirm({ title: "删除对话", description: "删除此对话？所有聊天记录将一并删除。", confirmLabel: "删除", destructive: true })) return;
    const prev = conversations;
    const previousActiveId = activeId;
    setConversations((curr) => {
      const remaining = curr.filter((c) => c.id !== id);
      if (id === activeId) {
        if (remaining.length > 0) {
          setActiveId(remaining[0].id);
        } else {
          const newId = randomId();
          const c: Conversation = { id: newId, title: "新对话", createdAt: new Date().toISOString() };
          setActiveId(newId);
          return [c];
        }
      }
      return remaining;
    });
    deleteConversation(id).catch(() => {
      setConversations(prev);
      setActiveId(previousActiveId);
      toast.error("删除对话失败");
    });
  };

  const handleSelectConv = (id: string) => {
    if (id === activeId) return;
    abortRef.current?.abort(); // 取消正在进行的流式请求，避免幽灵 loading 消息
    setActiveId(id);
    setMessages([]);
  };

  const scrollToBottom = (smooth = true) => {
    bottomRef.current?.scrollIntoView({ behavior: smooth ? "smooth" : "auto" });
  };

  // Keep visibleCount in sync when messages change (e.g., history load, conversation switch)
  useEffect(() => {
    setVisibleCount((prev) => Math.max(prev, Math.min(messages.length, MAX_RENDERED)));
  }, [messages.length]);

  const handleScroll = useCallback(() => {
    const el = listRef.current;
    if (!el) return;
    const dist = el.scrollHeight - el.scrollTop - el.clientHeight;
    setShowScrollBtn(dist > 120);
  }, []);

  useEffect(() => {
    const el = listRef.current;
    if (!el) return;
    const nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 120;
    if (nearBottom || !showScrollBtn) {
      // 流式期间瞬时跟随（smooth 会被高频打断产生拖拽感），完成/新消息时平滑
      scrollToBottom(!loading);
    }
  }, [messages, loading, showScrollBtn]);

  // Abort in-flight stream on unmount
  useEffect(() => {
    return () => {
      abortRef.current?.abort();
      if (tokenFlushRafRef.current !== null) cancelAnimationFrame(tokenFlushRafRef.current);
    };
  }, []);

  const doSend = useCallback(async (text: string) => {
    lastQuery.current = text;
    const convId = activeId; // 快照：防止流式过程中切换会话导致状态错乱

    // 首条消息自动命名
    if (!titledRef.current) {
      titledRef.current = true;
      const title = text.length > 40 ? text.slice(0, 40) + "..." : text;
      setConversations((prev) => prev.map((c) => c.id === convId ? { ...c, title } : c));
    }

    const userMsg: Message = { id: randomId(), role: "user", content: text };
    const assistantMsg: Message = { id: randomId(), role: "assistant", content: "", loading: true };
    const assistantMsgId = assistantMsg.id; // 稳定引用，不依赖闭包

    setMessages((prev) => [...prev, userMsg, assistantMsg]);
    setInput("");
    setLoading(true);
    setTimeout(() => scrollToBottom(false), 50);

    const controller = new AbortController();
    abortRef.current = controller;

    // Frontend timeout: abort if stream doesn't complete within 2 minutes
    let streamTimeout: ReturnType<typeof setTimeout> | undefined;
    const resetStreamTimeout = () => {
      if (streamTimeout) clearTimeout(streamTimeout);
      streamTimeout = setTimeout(() => {
        controller.abort();
        setMessages((prev) =>
          prev.map((m) =>
            m.id === assistantMsgId && !m.content
              ? { ...m, content: "AI 响应超时，请重试", error: true, loading: false }
              : m
          )
        );
        toast.error("AI 响应超时，请重试");
      }, 120_000);
    };
    resetStreamTimeout();

    try {
      const stream = await chatStreamV2(text, docUuid ?? undefined, convId, docId ?? undefined, activityType ?? undefined, contextHint ?? undefined, controller.signal, mode, sectionId ?? undefined, subjectId ?? undefined);
      if (!stream) {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === assistantMsgId ? { ...m, content: "服务器未返回数据流，请稍后重试", error: true, loading: false } : m
          )
        );
        toast.error("服务器未返回数据流，请稍后重试");
        return;
      }
      const reader = stream.getReader();
      if (!reader) throw new Error("不支持流式读取");

      for await (const { data } of parseSSEStream(reader, controller.signal)) {
        // 仅在当前会话仍为目标会话时更新消息，防止切换会话后 token 写入错误会话
        if (activeIdRef.current !== convId) continue;
        if (data.token) {
          resetStreamTimeout();
          // rAF 合帧：token 先进缓冲，每帧一次批量入列
          pendingTokensRef.current += data.token as string;
          if (tokenFlushRafRef.current === null) {
            tokenFlushRafRef.current = requestAnimationFrame(() => {
              tokenFlushRafRef.current = null;
              const chunk = pendingTokensRef.current;
              if (!chunk) return;
              pendingTokensRef.current = "";
              setMessages((prev) =>
                prev.map((m) =>
                  m.id === assistantMsgId ? { ...m, content: m.content + chunk } : m
                )
              );
            });
          }
        } else if (data.activity) {
          const act = data.activity as { kind: string; title: string; status: string; detail?: string };
          if (act.kind === "tool") {
            setMessages((prev) =>
              prev.map((m) => {
                if (m.id !== assistantMsgId) return m;
                const steps = [...(m.toolSteps || [])];
                const existing = steps.findIndex(
                  (s) => s.title === act.title && s.status === "running"
                );
                if (act.status === "done" && existing >= 0) {
                  steps[existing] = { ...steps[existing], status: "done", detail: act.detail };
                } else {
                  steps.push({
                    toolName: act.title,
                    title: act.title,
                    status: act.status as "running" | "done",
                    detail: act.detail,
                  });
                }
                return { ...m, toolSteps: steps };
              })
            );
          } else {
            setMessages((prev) =>
              prev.map((m) =>
                m.id === assistantMsgId ? { ...m, activity: act } : m
              )
            );
          }
        } else if (data.sources) {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId ? { ...m, sources: data.sources as SourceRef[] } : m
            )
          );
        } else if (data.error) {
          const errText = String(data.error);
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId ? { ...m, content: errText, error: true } : m
            )
          );
          toast.error("生成失败", { description: errText });
        } else if (data.part) {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId
                ? { ...m, parts: [...(m.parts || []), data.part as PartData], ...((data.part as PartData).type === "confirm_action" ? { loading: false } : {}) }
                : m
            )
          );
        } else if (data.done) {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === assistantMsgId
                ? { ...m, path: (data.done as { path: string }).path, latencyMs: (data.done as { latencyMs: number }).latencyMs }
                : m
            )
          );
        }
      }
      await reader.cancel().catch(() => { /* abort 或 stream 已关闭，忽略 */ });

      // Clear loading flag on normal completion so parts/cards render
      setMessages((prev) =>
        prev.map((m) => m.id === assistantMsgId ? { ...m, loading: false } : m)
      );

      // Generate follow-up suggestions from the response
      if (activeIdRef.current === convId) {
        setMessages((prev) => {
          const msg = prev.find((m) => m.id === assistantMsgId);
          if (!msg || !msg.content || msg.error) return prev;
          const followUps = generateFollowUps(msg.content);
          if (followUps.length === 0) return prev;
          return prev.map((m) => m.id === assistantMsgId ? { ...m, followUps } : m);
        });
      }
    } catch (err: unknown) {
      if ((err instanceof DOMException && err.name === "AbortError") || (err instanceof Error && (err.name === "AbortError" || /aborted/i.test(err.message)))) {
        // Keep partial content if any was received
        setMessages((prev) =>
          prev.map((m) =>
            m.id === assistantMsgId && !m.content
              ? { ...m, loading: false }
              : m.id === assistantMsgId
                ? { ...m, loading: false }
                : m
          )
        );
        return;
      }
      const msg = err instanceof Error ? err.message : "网络请求失败";
      // Preserve already-received content — don't wipe it with the error
      if (activeIdRef.current === convId) {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === assistantMsgId && !m.content
              ? { ...m, content: msg, error: true }
              : m
          )
        );
      }
      if (msg.includes("chunked") || msg.includes("interrupted") || msg.includes("network")) {
        // Connection interrupted after content received — content is preserved, just notify
        toast.error("连接中断，但已收到的内容已保留", { duration: 3000 });
      }
    } finally {
      if (streamTimeout) clearTimeout(streamTimeout);
      setLoading(false);
      abortRef.current = null;
    }
  }, [docUuid, docId, activityType, contextHint, activeId, mode, sectionId, subjectId]);

  const handleSend = useCallback((overrideText?: string) => {
    const text = (overrideText ?? input).trim();
    if (!text || loading) return;
    doSend(text);
  }, [input, loading, doSend]);

  const handleRetry = useCallback(() => {
    if (loading) return;
    setMessages((prev) => {
      const idx = prev.length - 1;
      if (idx < 0 || prev[idx].role !== "assistant" || !prev[idx].error) return prev;
      return prev.slice(0, idx - 1);
    });
    const q = lastQuery.current;
    if (q) doSend(q);
  }, [loading, doSend]);

  const handleStop = useCallback(() => {
    // Mark the in-flight assistant message as stopped before aborting
    setMessages((prev) =>
      prev.map((m) => m.role === "assistant" && m.loading ? { ...m, stopped: true } : m)
    );
    abortRef.current?.abort();
  }, []);

  const handleConfirmAction = useCallback(async (actionId: string, msgId: string) => {
    setMessages((prev) =>
      prev.map((m) => m.id === msgId ? { ...m, confirmState: "confirming" as const } : m)
    );
    try {
      const stream = await confirmAction(actionId);
      const reader = stream.getReader();
      let resultContent = "";
      const drillParts: PartData[] = [];

      for await (const { data } of parseSSEStream(reader)) {
        if (data.token) resultContent += data.token as string;
        if (data.part) {
          const part = data.part as PartData;
          if (part.type === "action_result") {
            resultContent = JSON.stringify(part.data);
          }
          if (part.type === "drill") {
            drillParts.push(part);
          }
        }
        if (data.error) resultContent = "执行失败: " + String(data.error);
      }
      reader.cancel();

      setMessages((prev) =>
        prev.map((m) => m.id === msgId
          ? { ...m, confirmState: "confirmed" as const, confirmResult: resultContent || "执行完成",
              parts: [...(m.parts || []), ...drillParts] }
          : m)
      );
    } catch (e) {
      setMessages((prev) =>
        prev.map((m) => m.id === msgId
          ? { ...m, confirmState: "confirmed" as const, confirmResult: "执行失败: " + (e instanceof Error ? e.message : "网络错误") }
          : m)
      );
    }
  }, []);

  const handleCancelAction = useCallback((msgId: string) => {
    setMessages((prev) =>
      prev.map((m) => m.id === msgId ? { ...m, confirmState: "cancelled" as const } : m)
    );
  }, []);

  return (
    <div className="flex flex-col h-full">
      {/* 会话下拉 */}
      <div className="border-b bg-card/50 shrink-0 relative">
        <div className="flex items-center gap-1.5 px-3 py-1.5">
          <button
            type="button"
            onClick={() => setConvDropdownOpen((v) => !v)}
            className="flex items-center gap-2 flex-1 min-w-0 min-h-[40px] px-2.5 rounded-lg hover:bg-muted/60 transition-colors"
            aria-label="切换会话"
            aria-expanded={convDropdownOpen}
          >
            <span className="w-1.5 h-1.5 rounded-full bg-primary shrink-0" />
            <MessageSquare className="h-3.5 w-3.5 text-muted-foreground shrink-0" />
            <span className="text-xs font-medium truncate">{conversations.find((c) => c.id === activeId)?.title ?? "新对话"}</span>
            <ChevronDown className={cn("h-3.5 w-3.5 text-muted-foreground/60 ml-auto transition-transform shrink-0", convDropdownOpen && "rotate-180")} />
          </button>
          <button
            type="button"
            onClick={handleNewConv}
            title="新建对话"
            aria-label="新建对话"
            className="flex items-center justify-center min-w-[40px] min-h-[40px] rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted/60 transition-colors"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        {convDropdownOpen && (
          <>
            <div className="fixed inset-0 z-20" onClick={() => setConvDropdownOpen(false)} aria-hidden="true" />
            <div className="absolute left-2 right-2 top-full z-30 mt-1 rounded-xl border border-border bg-card shadow-lg overflow-hidden animate-in fade-in-0 zoom-in-95 duration-150">
              <div className="p-2 border-b border-border">
                <div className="relative flex items-center">
                  <Search className="absolute left-2.5 h-3.5 w-3.5 text-muted-foreground/50 pointer-events-none" />
                  <input
                    type="text"
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder="搜索对话..."
                    className="w-full h-9 min-h-[36px] pl-8 pr-8 text-xs bg-background border border-border/60 rounded-lg outline-none focus:border-primary/40 focus:ring-1 focus:ring-primary/20 transition-colors placeholder:text-muted-foreground/40"
                  />
                  {searchQuery && (
                    <button
                      onClick={() => { setSearchQuery(""); setDebouncedQuery(""); }}
                      className="absolute right-2 p-1.5 -mr-1 rounded-md hover:bg-muted/60 text-muted-foreground/50 hover:text-foreground transition-colors"
                      aria-label="清除搜索"
                    >
                      <XIcon className="h-3.5 w-3.5" />
                    </button>
                  )}
                </div>
              </div>
              <div className="max-h-64 overflow-y-auto py-1">
                {filteredConversations.length === 0 && debouncedQuery.trim() ? (
                  <p className="text-[11px] text-muted-foreground/50 px-3 py-3 select-none text-center">未找到相关对话</p>
                ) : (
                  filteredConversations.map((c) => {
                    const isActive = c.id === activeId;
                    const isRenaming = renamingId === c.id;
                    const handleRename = async () => {
                      const title = renameTitle.trim();
                      if (!title || title === c.title) { setRenamingId(null); return; }
                      try {
                        await renameConversation(c.id, title);
                        setConversations((prev) => prev.map((x) => x.id === c.id ? { ...x, title } : x));
                      } catch { toast.error("重命名失败"); }
                      setRenamingId(null);
                    };
                    const titleText = c.title;
                    const q = debouncedQuery.trim().toLowerCase();
                    let titleNode: React.ReactNode = titleText;
                    if (q && !isRenaming) {
                      const idx = titleText.toLowerCase().indexOf(q);
                      if (idx >= 0) {
                        titleNode = (
                          <>
                            {titleText.slice(0, idx)}
                            <mark className="bg-primary/20 text-foreground rounded-sm px-px">{titleText.slice(idx, idx + q.length)}</mark>
                            {titleText.slice(idx + q.length)}
                          </>
                        );
                      }
                    }
                    return (
                      <div
                        key={c.id}
                        onClick={() => { if (!isRenaming) { handleSelectConv(c.id); setConvDropdownOpen(false); } }}
                        className={cn(
                          "group flex items-center gap-2 px-2.5 py-2 mx-1 rounded-lg cursor-pointer transition-colors select-none",
                          isActive ? "bg-primary/10 text-foreground" : "text-muted-foreground hover:bg-muted/60 hover:text-foreground"
                        )}
                      >
                        <span className={cn("w-1.5 h-1.5 rounded-full shrink-0", isActive ? "bg-primary" : "bg-transparent")} />
                        {isRenaming ? (
                          <input
                            value={renameTitle}
                            onChange={(e) => setRenameTitle(e.target.value)}
                            onKeyDown={(e) => { if (e.key === "Enter") handleRename(); if (e.key === "Escape") setRenamingId(null); }}
                            onBlur={handleRename}
                            autoFocus
                            className="flex-1 bg-background border border-primary/30 rounded px-1.5 py-0.5 text-xs outline-none min-h-[28px]"
                            onClick={(e) => e.stopPropagation()}
                          />
                        ) : (
                          <span className="flex-1 truncate text-xs" title={c.title}>{titleNode}</span>
                        )}
                        {!isRenaming && (
                          <div className="flex items-center gap-0.5 opacity-0 group-hover:opacity-100 max-md:opacity-100 transition-opacity">
                            <button
                              onClick={(e) => { e.stopPropagation(); setRenamingId(c.id); setRenameTitle(c.title); }}
                              className="p-1.5 max-md:min-w-[44px] max-md:min-h-[44px] max-md:flex max-md:items-center max-md:justify-center rounded hover:bg-muted text-muted-foreground hover:text-foreground"
                              title="重命名"
                              aria-label="重命名"
                            >
                              <Pencil className="h-3 w-3" />
                            </button>
                            <button
                              onClick={(e) => handleDeleteConv(e, c.id)}
                              className="p-1.5 max-md:min-w-[44px] max-md:min-h-[44px] max-md:flex max-md:items-center max-md:justify-center rounded hover:bg-destructive/10 text-muted-foreground hover:text-destructive"
                              title="删除对话"
                              aria-label="删除对话"
                            >
                              <Trash2 className="h-3 w-3" />
                            </button>
                          </div>
                        )}
                      </div>
                    );
                  })
                )}
              </div>
            </div>
          </>
        )}
      </div>

      {/* 消息列表 */}
      <div className="flex-1 relative overflow-hidden">
        <div
          ref={listRef}
          onScroll={handleScroll}
          className="absolute inset-0 overflow-y-auto"
          role="log"
          aria-live="polite"
          aria-label="对话消息"
        >
          {historyLoading ? (
            <div className="flex flex-col items-center justify-center h-full gap-4 text-muted-foreground">
              <div className="flex flex-col gap-3 w-full max-w-3xl mx-auto px-6 py-12">
                {[1, 2, 3].map((i) => (
                  <div key={i} className="animate-pulse space-y-2">
                    <div className={`h-3 bg-muted-foreground/10 rounded w-1/4 ${i % 2 === 0 ? "ml-auto" : ""}`} />
                    <div className={`h-12 bg-muted-foreground/5 rounded-lg ${i % 2 === 0 ? "ml-4" : "mr-4"}`} />
                  </div>
                ))}
                <p className="text-center text-xs text-muted-foreground/40 mt-2">加载历史记录中...</p>
              </div>
            </div>
          ) : messages.length === 0 ? (
            subjectId ? (
              <div className="flex flex-col items-center justify-center h-full text-center gap-2">
                <p className="font-brand-heading text-xl font-semibold text-foreground">就这门学科，随便问</p>
                <p className="text-sm text-muted-foreground max-w-sm">
                  对话基于学科内全部文档跨文档检索。可以让我查薄弱点、想到期闪卡，或直接问知识点。
                </p>
              </div>
            ) : docId ? (
              <div className="flex flex-col items-center justify-center h-full">
                <ContextCard docId={docId} onSuggestionClick={(q) => { if (!loading) doSend(q); }} />
              </div>
            ) : (
              <EmptyState activityType={activityType} docId={docId} contextHint={contextHint} onSelectQuestion={(q) => { if (!loading) doSend(q); }} />
            )
          ) : (
            <div className="mx-auto max-w-3xl">
              {messages.length > MAX_RENDERED && (
                <div className="text-center py-3">
                  <Button
                    variant="ghost"
                    size="sm"
                    className="text-xs text-muted-foreground"
                    onClick={() => setVisibleCount((c) => Math.min(c + 50, messages.length))}
                  >
                    显示更早的消息 ({messages.length - visibleCount} 条)
                  </Button>
                </div>
              )}
              {visibleMessages.map((m, idx) => (
                <MessageBubble
                  key={m.id}
                  message={m}
                  onRetry={handleRetry}
                  docId={docId}
                  isLast={idx === visibleMessages.length - 1}
                  onFollowUp={(q) => { if (!loading) doSend(q); }}
                  onConfirmAction={handleConfirmAction}
                  onCancelAction={handleCancelAction}
                  onClarifySelect={(option) => { if (!loading) doSend(option); }}
                />
              ))}
              <div ref={bottomRef} className="h-1" />
            </div>
          )}
        </div>

        {showScrollBtn && !historyLoading && (
          <div className="absolute bottom-4 left-1/2 -translate-x-1/2 z-10">
            <Button
              size="icon"
              variant="secondary"
              className="min-w-[44px] min-h-[44px] rounded-full shadow-md"
              onClick={() => { scrollToBottom(true); setShowScrollBtn(false); }}
              aria-label="滚动到底部"
            >
              <ArrowDown className="h-4 w-4" />
            </Button>
          </div>
        )}
      </div>

      <ChatInput
        value={input}
        onChange={setInput}
        onSend={handleSend}
        onStop={handleStop}
        loading={loading}
        mode={mode}
        onModeChange={setMode}
        docId={docId}
        sectionId={sectionId}
        onSectionChange={setSectionId}
      />
      {confirmDialog}
    </div>
  );
}

function generateFollowUps(response: string): string[] {
  const chips: string[] = [];
  const boldTerms = [...response.matchAll(/\*\*([^*]{2,20})\*\*/g)].map((m) => m[1]);
  const unique = [...new Set(boldTerms)].slice(0, 3);
  if (unique.length >= 1) chips.push(`能详细讲讲「${unique[0]}」吗？`);
  if (unique.length >= 2) chips.push(`「${unique[0]}」和「${unique[1]}」有什么区别？`);
  chips.push("能举个例子说明吗？");
  return chips.slice(0, 3);
}

const SUGGESTED_QUESTIONS: Record<string, string[]> = {
  notes: [
    "这篇文章的核心论点是什么？",
    "作者用了哪些论据支持他的观点？",
    "这篇文章和我之前学的有什么关联？",
  ],
  mindmap: [
    "导图中的某个主题能展开讲讲吗？",
    "这些概念之间的逻辑关系是怎样的？",
    "能用一句话总结这张导图的核心吗？",
  ],
  flashcards: [
    "能举个实际应用的例子吗？",
    "这个概念为什么重要？",
    "考试一般会怎么考察这个知识点？",
  ],
  quiz: [
    "为什么其他选项不正确？",
    "能再详细解释一下这道题的原理吗？",
    "这类题型有什么解题技巧？",
  ],
  flownote: [
    "我应该重点复习哪些内容？",
    "这些知识点有什么内在联系？",
    "哪些内容我可能还没完全掌握？",
  ],
};

function getContextualQuestions(activityType: string | null, contextHint: string | null): string[] {
  const fallback = (activityType && SUGGESTED_QUESTIONS[activityType])
    ? SUGGESTED_QUESTIONS[activityType]
    : ["这篇文档主要讲了什么？", "帮我整理一下核心知识点", "生成一份学习笔记"];
  if (!contextHint) return fallback;
  const quoteMatch = contextHint.match(/"([^"]+)"/);
  const topic = quoteMatch ? quoteMatch[1] : "";
  if (!topic || topic.length > 50) return fallback;
  if (activityType === "flashcards") {
    return [`关于"${topic}"，能举个实际应用的例子吗？`, `"${topic}"和其他概念有什么联系？`, `考试一般会怎么考察"${topic}"？`];
  }
  if (activityType === "quiz") {
    return [`能详细解释一下"${topic}"的原理吗？`, `"${topic}"有哪些常见的误区？`, `关于"${topic}"，还有其他类似的题型吗？`];
  }
  if (activityType === "notes") {
    return [`能再详细解释一下"${topic}"吗？`, `"${topic}"的核心要点是什么？`, `关于"${topic}"，有哪些需要特别注意的地方？`];
  }
  return [`能详细解释一下"${topic}"吗？`, `"${topic}"在实际中如何应用？`, `"${topic}"和其他概念有什么联系？`];
}

function EmptyState({
  activityType,
  docId,
  contextHint,
  onSelectQuestion,
}: {
  activityType: string | null;
  docId: number | null;
  contextHint: string | null;
  onSelectQuestion: (text: string) => void;
}) {
  const questions = getContextualQuestions(activityType, contextHint);

  return (
    <div className="flex flex-col items-center justify-center h-full gap-5 text-muted-foreground px-6">
      <div className="flex flex-col items-center gap-3">
        <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-br from-primary to-[oklch(0.45_0.12_45)] text-primary-foreground shadow-sm">
          <span className="font-brand text-lg font-bold leading-none">M</span>
        </div>
        <h3 className="font-brand-heading text-xl font-semibold text-foreground text-center">{!docId ? "先选定一份学习材料" : "今天从哪里讲起？"}</h3>
        <p className="text-xs text-muted-foreground/60 max-w-[260px] leading-relaxed text-center">
          {!docId
            ? "导师基于单个文档回答。回到学习页在左侧选择文档（未上传请先上传），再开始提问"
            : "选好章节，试试 /出题 或直接告诉我你想学什么"}
        </p>
      </div>
      {docId && (
        <div className="flex flex-col gap-1.5 w-full max-w-xs">
          {questions.map((q) => (
            <button
              key={q}
              type="button"
              onClick={() => onSelectQuestion(q)}
              disabled={false}
              className="flex items-center gap-2 rounded-lg border border-border/50 bg-muted/20 px-3 py-2 text-xs text-left text-muted-foreground hover:text-foreground hover:border-primary/30 hover:bg-muted/40 active:scale-[0.98] transition-all"
            >
              <Sparkles className="h-3 w-3 shrink-0 text-primary/50" />
              <span>{q}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
