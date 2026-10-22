"use client";

import { useEffect, useState } from "react";
import { ChevronDown } from "lucide-react";
import { cn } from "@/lib/utils";

const MODES = [
  { id: "EXPLAIN", label: "讲解", desc: "讲清概念与原理" },
  { id: "SOCRATIC", label: "启发", desc: "先问你，再展开" },
  { id: "EXAM", label: "应试", desc: "考点 · 踩点 · 陷阱" },
] as const;

export function ModeSelector({ value, onChange }: { value: string; onChange: (m: string) => void }) {
  const [open, setOpen] = useState(false);
  const current = MODES.find((m) => m.id === value) ?? MODES[0];

  // Esc 关闭锚定下拉（AGENTS：锚定式下拉必须可键盘退出）
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        setOpen(false);
      }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [open]);

  return (
    <div className="relative shrink-0">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className="flex items-center gap-1.5 rounded-full border border-border/60 bg-card px-2.5 py-1 text-[11px] font-medium transition-colors hover:border-primary/40 min-h-[28px]"
        aria-expanded={open}
        aria-haspopup="menu"
        aria-label="选择教学模式"
      >
        <span className="w-1.5 h-1.5 rounded-full bg-primary" />
        {current.label}
        <ChevronDown className={cn("h-3 w-3 text-muted-foreground/60 transition-transform", open && "rotate-180")} />
      </button>
      {open && (
        <>
          <div className="fixed inset-0 z-20" onClick={() => setOpen(false)} aria-hidden="true" />
          <div className="absolute bottom-full left-0 z-30 mb-1.5 w-48 rounded-xl border border-border bg-card shadow-lg overflow-hidden p-1 animate-in fade-in-0 zoom-in-95 duration-150" role="menu">
            {MODES.map((m) => (
              <button
                key={m.id}
                type="button"
                role="menuitem"
                onClick={() => { onChange(m.id); setOpen(false); }}
                className={cn(
                  "flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left transition-colors",
                  m.id === value ? "bg-primary/10" : "hover:bg-muted/60"
                )}
              >
                <span className={cn("w-1.5 h-1.5 rounded-full shrink-0", m.id === value ? "bg-primary" : "bg-transparent")} />
                <div className="flex-1 min-w-0">
                  <div className="text-xs font-medium text-foreground">{m.label}</div>
                  <div className="text-[11px] text-muted-foreground/70 mt-0.5">{m.desc}</div>
                </div>
              </button>
            ))}
          </div>
        </>
      )}
    </div>
  );
}
