"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { chatStream } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { Loader2, Send, User, Sparkles } from "lucide-react";
import { toast } from "sonner";

interface ChatMsg {
  role: "user" | "assistant";
  content: string;
}

/**
 * 学科空间对话面板 — 走 /chat/stream（v1 RAG），检索范围=学科全部文档。
 * 说明：v2 Agent 导师（工具调用）暂不支持学科范围，后续版本补齐。
 */
export function SubjectChatPanel({ subjectId, subjectName }: { subjectId: number; subjectName: string }) {
  const [messages, setMessages] = useState<ChatMsg[]>([]);
  const [input, setInput] = useState("");
  const [loading, setLoading] = useState(false);
  const abortRef = useRef<AbortController | null>(null);
  const scrollRef = useRef<HTMLDivElement>(null);
  const sessionIdRef = useRef<string>(`subject-${subjectId}-${Date.now()}`);

  useEffect(() => {
    sessionIdRef.current = `subject-${subjectId}-${Date.now()}`;
    setMessages([]);
    setInput("");
    abortRef.current?.abort();
  }, [subjectId]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: "smooth" });
  }, [messages]);

  const send = useCallback(async () => {
    const text = input.trim();
    if (!text || loading) return;
    setInput("");
    setMessages((prev) => [...prev, { role: "user", content: text }, { role: "assistant", content: "" }]);
    setLoading(true);
    const controller = new AbortController();
    abortRef.current = controller;
    try {
      const stream = await chatStream(
        text, undefined, sessionIdRef.current, undefined, "SUBJECT_CHAT", undefined,
        controller.signal, undefined, undefined, subjectId,
      );
      const reader = stream.getReader();
      const decoder = new TextDecoder();
      let buffer = "";
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        const lines = buffer.split("\n");
        buffer = lines.pop() ?? "";
        for (const line of lines) {
          const trimmed = line.trim();
          if (!trimmed.startsWith("data:")) continue;
          const payload = trimmed.slice(5).trim();
          if (!payload || payload === "[DONE]") continue;
          try {
            const evt = JSON.parse(payload);
            if (typeof evt.token === "string") {
              setMessages((prev) => {
                const next = [...prev];
                const last = next[next.length - 1];
                if (last?.role === "assistant") next[next.length - 1] = { ...last, content: last.content + evt.token };
                return next;
              });
            } else if (typeof evt.error === "string") {
              setMessages((prev) => {
                const next = [...prev];
                const last = next[next.length - 1];
                if (last?.role === "assistant") next[next.length - 1] = { ...last, content: `出错了：${evt.error}` };
                return next;
              });
            }
          } catch { /* 非 JSON 行忽略 */ }
        }
      }
    } catch (e) {
      if ((e as Error).name !== "AbortError") {
        toast.error("对话失败，请稍后再试");
        setMessages((prev) => prev.slice(0, -1));
      }
    } finally {
      setLoading(false);
      if (abortRef.current === controller) abortRef.current = null;
    }
  }, [input, loading, subjectId]);

  return (
    <div className="flex flex-col h-full">
      <div ref={scrollRef} className="flex-1 overflow-y-auto px-4 sm:px-8 py-4 space-y-4">
        {messages.length === 0 && (
          <div className="flex flex-col items-center justify-center h-full text-center gap-3 py-16">
            <Sparkles className="h-8 w-8 text-muted-foreground/50" />
            <p className="text-sm text-muted-foreground max-w-sm">
              基于「{subjectName}」下全部文档的跨文档对话。可以问综合性的问题，比如「这几份资料里关于 X 的知识点有什么关联」。
            </p>
          </div>
        )}
        {messages.map((m, i) => (
          <div key={i} className={`flex gap-2.5 ${m.role === "user" ? "justify-end" : ""}`}>
            {m.role === "assistant" && (
              <span className="h-7 w-7 rounded-lg bg-primary/10 text-primary flex items-center justify-center shrink-0 mt-0.5">
                <Sparkles className="h-3.5 w-3.5" />
              </span>
            )}
            <div
              className={`max-w-[80%] rounded-2xl px-3.5 py-2.5 text-sm whitespace-pre-wrap leading-relaxed ${
                m.role === "user" ? "bg-primary text-primary-foreground" : "bg-muted/60"
              }`}
            >
              {m.content}
              {m.role === "assistant" && loading && i === messages.length - 1 && !m.content && (
                <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
              )}
            </div>
            {m.role === "user" && (
              <span className="h-7 w-7 rounded-lg bg-muted flex items-center justify-center shrink-0 mt-0.5">
                <User className="h-3.5 w-3.5" />
              </span>
            )}
          </div>
        ))}
      </div>
      <div className="shrink-0 border-t border-border/50 px-4 sm:px-8 py-3">
        <div className="flex gap-2 items-end max-w-3xl mx-auto">
          <Textarea
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); send(); }
            }}
            placeholder="就这门学科的全部资料提问…"
            className="min-h-[44px] max-h-32 resize-none rounded-xl"
            rows={1}
          />
          <Button size="icon" className="rounded-xl h-11 w-11 shrink-0" onClick={send} disabled={loading || !input.trim()}>
            {loading ? <Loader2 className="h-4 w-4 animate-spin" /> : <Send className="h-4 w-4" />}
          </Button>
        </div>
      </div>
    </div>
  );
}
