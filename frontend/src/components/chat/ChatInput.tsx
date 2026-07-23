"use client";

import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { Send, Square, Slash } from "lucide-react";
import { useEffect, useRef, KeyboardEvent, useCallback } from "react";
import { ModeSelector } from "./ModeSelector";
import { SectionChips } from "./SectionChips";
import { cn } from "@/lib/utils";

// 斜杠命令定义
const SLASH_COMMANDS = [
  { cmd: "/出题", desc: "生成测验题", apply: (v: string) => v.replace(/^\/出题\s*/, "").trim() || "给我出10道题" },
  { cmd: "/闪卡", desc: "生成记忆闪卡", apply: (v: string) => v.replace(/^\/闪卡\s*/, "").trim() || "帮我生成闪卡" },
  { cmd: "/笔记", desc: "提取考点笔记", apply: (v: string) => v.replace(/^\/笔记\s*/, "").trim() || "帮我生成考点笔记" },
  { cmd: "/规划", desc: "今日学习计划", apply: (_v: string) => "帮我规划今天的学习" },
] as const;

const MODE_COMMANDS: Record<string, string> = {
  "/讲解": "EXPLAIN",
  "/启发": "SOCRATIC",
  "/应试": "EXAM",
};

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

  const resolveSlashCommand = useCallback((text: string): { transformed: string; newMode?: string } | null => {
    // Mode-switch commands
    for (const [cmd, newMode] of Object.entries(MODE_COMMANDS)) {
      if (text.trim() === cmd) return { transformed: "", newMode };
    }
    // Action commands
    for (const { cmd, apply } of SLASH_COMMANDS) {
      if (text.startsWith(cmd)) return { transformed: apply(text) };
    }
    return null;
  }, []);

  const handleKeyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      if (!loading && value.trim()) {
        const resolved = resolveSlashCommand(value.trim());
        if (resolved) {
          if (resolved.newMode) {
            onModeChange(resolved.newMode);
            onChange("");
            return;
          }
          // Transform slash command to natural message then send
          if (resolved.transformed) {
            onChange(resolved.transformed);
            // Use setTimeout to let React batch the onChange before send
            setTimeout(() => onSend(), 0);
            return;
          }
        }
        onSend();
      }
    }
    // Tab completion for slash commands
    if (e.key === "Tab" && value.startsWith("/")) {
      e.preventDefault();
      const match = SLASH_COMMANDS.find(({ cmd }) => cmd.startsWith(value.trim()));
      if (match) onChange(match.cmd + " ");
    }
  };

  const handleSelectCommand = (cmd: string) => {
    if (MODE_COMMANDS[cmd]) {
      onModeChange(MODE_COMMANDS[cmd]);
      onChange("");
      return;
    }
    onChange(cmd + " ");
    ref.current?.focus();
  };

  const showCommands = value.startsWith("/") && value.length <= 6;
  const filteredCommands = showCommands
    ? SLASH_COMMANDS.filter(({ cmd }) => cmd.startsWith(value.trim() || "/"))
    : [];

  return (
    <div className="relative z-20 border-t bg-background px-4 py-3">
      <div className="mx-auto max-w-3xl space-y-2">
        <div className="flex items-center gap-3">
          <ModeSelector value={mode} onChange={onModeChange} />
          <div className="flex-1 overflow-hidden">
            <SectionChips docId={docId} value={sectionId} onChange={onSectionChange} />
          </div>
        </div>
        <div className="flex items-end gap-2 relative">
          <Textarea
            ref={ref}
            value={value}
            onChange={(e) => onChange(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder="输入问题或 /出题 /闪卡 /笔记..."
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

        {/* 斜杠命令 hint */}
        {showCommands && (
          <div className="flex flex-wrap items-center gap-1">
            <Slash className="h-3 w-3 text-muted-foreground/40 shrink-0" />
            <span className="text-[11px] text-muted-foreground/40 mr-1">命令：</span>
            {[...SLASH_COMMANDS, ...Object.entries(MODE_COMMANDS).map(([cmd, _mode]) => {
              const labels: Record<string, string> = { "/讲解": "模式→精讲", "/启发": "模式→启发", "/应试": "模式→应试" };
              return { cmd, desc: labels[cmd] || "", apply: () => "" };
            })].map(({ cmd, desc }) => {
              const labels: Record<string, string> = { "/讲解": "模式→精讲", "/启发": "模式→启发", "/应试": "模式→应试" };
              const label = desc || labels[cmd] || "";
              const isMatch = filteredCommands.some(({ cmd: fc }) => fc === cmd);
              return (
                <button
                  key={cmd}
                  type="button"
                  onClick={() => handleSelectCommand(cmd)}
                  className={cn(
                    "inline-flex items-center gap-1 px-2 py-0.5 rounded-md text-[11px] transition-colors",
                    isMatch
                      ? "bg-primary/10 text-primary font-medium"
                      : "text-muted-foreground/60 hover:text-foreground hover:bg-muted/40"
                  )}
                >
                  <code className="text-[10px]">{cmd}</code>
                  {label && <span className="opacity-50">{label}</span>}
                </button>
              );
            })}
            <span className="text-[10px] text-muted-foreground/30 ml-1">Tab 补全</span>
          </div>
        )}
      </div>
    </div>
  );
}
