"use client";

import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { Send, Square } from "lucide-react";
import { useEffect, useRef, useState, KeyboardEvent, useCallback } from "react";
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
  onSend: (text?: string) => void;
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
  const [activeCmdIndex, setActiveCmdIndex] = useState(0);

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
    // 斜杠命令菜单键盘导航
    if (showCommands && filteredCommands.length > 0) {
      if (e.key === "ArrowDown") {
        e.preventDefault();
        setActiveCmdIndex((i) => (i + 1) % filteredCommands.length);
        return;
      }
      if (e.key === "ArrowUp") {
        e.preventDefault();
        setActiveCmdIndex((i) => (i - 1 + filteredCommands.length) % filteredCommands.length);
        return;
      }
      if (e.key === "Enter" && !e.shiftKey) {
        e.preventDefault();
        const target = filteredCommands[activeCmdIndex] ?? filteredCommands[0];
        if (target) handleSelectCommand(target.cmd);
        return;
      }
      if (e.key === "Escape") {
        e.preventDefault();
        onChange("");
        return;
      }
    }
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
            onChange("");
            onSend(resolved.transformed);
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

  const allCommands = [
    ...SLASH_COMMANDS.map(({ cmd, desc }) => ({ cmd, desc })),
    ...Object.entries(MODE_COMMANDS).map(([cmd]) => ({
      cmd,
      desc: ({ "/讲解": "切换到精讲模式", "/启发": "切换到启发模式", "/应试": "切换到应试模式" } as Record<string, string>)[cmd] ?? "",
    })),
  ];
  const showCommands = value.startsWith("/") && value.length <= 6 && !value.includes(" ");
  const filteredCommands = showCommands
    ? allCommands.filter(({ cmd }) => cmd.startsWith(value.trim() || "/"))
    : [];
  useEffect(() => { setActiveCmdIndex(0); }, [value]);

  return (
    <div className="relative z-20 border-t bg-background px-4 py-3">
      <div className="mx-auto max-w-3xl space-y-2">
        <div className="flex items-center gap-3">
          <ModeSelector value={mode} onChange={onModeChange} />
          <div className="flex-1">
            <SectionChips docId={docId} value={sectionId} onChange={onSectionChange} />
          </div>
        </div>
        <div className="flex items-end gap-2 relative">
          {showCommands && filteredCommands.length > 0 && (
            <div className="absolute bottom-full left-0 right-0 z-30 mb-1.5 rounded-xl border border-border bg-card shadow-lg overflow-hidden p-1 animate-in fade-in-0 zoom-in-95 duration-150">
              <div className="px-2 py-1 text-[10px] text-muted-foreground/50 uppercase tracking-wide">命令</div>
              {filteredCommands.map((c, idx) => (
                <button
                  key={c.cmd}
                  type="button"
                  onMouseEnter={() => setActiveCmdIndex(idx)}
                  onClick={() => handleSelectCommand(c.cmd)}
                  className={cn(
                    "flex w-full items-center gap-2.5 rounded-lg px-2.5 py-2 text-left transition-colors",
                    idx === activeCmdIndex ? "bg-primary/10" : "hover:bg-muted/60"
                  )}
                >
                  <code className={cn("text-[11px] px-1.5 py-0.5 rounded shrink-0", idx === activeCmdIndex ? "bg-primary/15 text-primary" : "bg-muted text-muted-foreground")}>{c.cmd}</code>
                  <span className="text-[11px] text-muted-foreground/70 truncate">{c.desc}</span>
                </button>
              ))}
              <div className="px-2 py-1 mt-0.5 flex items-center gap-1.5 text-[10px] text-muted-foreground/40">
                <kbd className="px-1 py-0.5 rounded border border-border/60">↑↓</kbd><span>选择</span>
                <kbd className="px-1 py-0.5 rounded border border-border/60">Enter</kbd><span>确认</span>
                <kbd className="px-1 py-0.5 rounded border border-border/60">Esc</kbd><span>取消</span>
              </div>
            </div>
          )}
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
            <Button size="icon" onClick={() => onSend()} disabled={!value.trim()} aria-label="发送" className="shrink-0 h-11 w-11 rounded-xl">
              <Send className="h-3.5 w-3.5" />
            </Button>
          )}
        </div>
      </div>
    </div>
  );
}
