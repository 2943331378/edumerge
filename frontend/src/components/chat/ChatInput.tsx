"use client";

import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { Send, Square } from "lucide-react";
import { useEffect, useRef, KeyboardEvent } from "react";
import { ModeSelector } from "./ModeSelector";
import { SectionChips } from "./SectionChips";

interface ChatInputProps {
  value: string;
  onChange: (v: string) => void;
  onSend: () => void;
  onStop: () => void;
  loading: boolean;
  mode: string;
  onModeChange: (m: string) => void;
  docId: number | null;
  sectionId: string | null;
  onSectionChange: (id: string | null) => void;
}

export function ChatInput({ value, onChange, onSend, onStop, loading, mode, onModeChange, docId, sectionId, onSectionChange }: ChatInputProps) {
  const ref = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    if (window.matchMedia("(hover: hover)").matches) ref.current?.focus();
  }, []);

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    el.style.height = "auto";
    const maxH = Math.max(80, window.innerHeight * 0.3);
    el.style.height = Math.min(el.scrollHeight, maxH) + "px";
  }, [value]);

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      if (!loading && value.trim()) onSend();
    }
  };

  return (
    <div className="relative z-20 border-t bg-background px-4 py-3">
      <div className="mx-auto max-w-3xl space-y-2">
        <div className="flex items-center gap-3">
          <ModeSelector value={mode} onChange={onModeChange} />
          <div className="flex-1 overflow-hidden">
            <SectionChips docId={docId} value={sectionId} onChange={onSectionChange} />
          </div>
        </div>
        <div className="flex items-end gap-2">
          <Textarea
            ref={ref}
            value={value}
            onChange={(e) => onChange(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder="输入问题，Enter 发送..."
            rows={1}
            className="min-h-[46px] resize-none rounded-2xl border-muted-foreground/15 bg-muted/30 focus-visible:ring-0 focus-visible:border-primary/30 transition-colors"
          />
          {loading ? (
            <Button size="icon" variant="outline" onClick={onStop} aria-label="停止生成" className="shrink-0 h-11 w-11 rounded-xl">
              <Square className="h-3.5 w-3.5" />
            </Button>
          ) : (
            <Button size="icon" onClick={onSend} disabled={!value.trim()} aria-label="发送" className="shrink-0 h-11 w-11 rounded-xl">
              <Send className="h-3.5 w-3.5" />
            </Button>
          )}
        </div>
      </div>
    </div>
  );
}
