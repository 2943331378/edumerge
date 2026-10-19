"use client";

import { useEffect, useState } from "react";
import { getDocumentOutline, type OutlineSection } from "@/lib/api";
import { ChevronDown } from "lucide-react";
import { cn } from "@/lib/utils";

export function SectionChips({
  docId,
  value,
  onChange,
}: {
  docId: number | null;
  value: string | null;
  onChange: (id: string | null) => void;
}) {
  const [sections, setSections] = useState<OutlineSection[]>([]);
  const [open, setOpen] = useState(false);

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

  useEffect(() => {
    if (!docId) { setSections([]); return; }
    let cancelled = false;
    getDocumentOutline(docId)
      .then((data) => { if (!cancelled) setSections(data.outline?.sections ?? []); })
      .catch(() => { if (!cancelled) setSections([]); });
    return () => { cancelled = true; };
  }, [docId]);

  if (!docId || sections.length === 0) return null;

  const current = sections.find((s) => s.id === value);
  const label = current
    ? (current.title.length > 12 ? current.title.slice(0, 12) + "\u2026" : current.title)
    : "\u5168\u4e66";

  return (
    <div className="relative min-w-0 flex-1">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className="flex items-center gap-1.5 rounded-full border border-border/60 bg-card px-2.5 py-1 text-[11px] w-full min-h-[28px] transition-colors hover:border-primary/40"
        aria-expanded={open}
        aria-haspopup="menu"
        aria-label="选择章节"
      >
        <span className={cn("w-1.5 h-1.5 rounded-full shrink-0", value ? "bg-primary" : "bg-muted-foreground/40")} />
        <span className="truncate flex-1 text-left">{label}</span>
        <ChevronDown className={cn("h-3 w-3 text-muted-foreground/60 shrink-0 transition-transform", open && "rotate-180")} />
      </button>
      {open && (
        <>
          <div className="fixed inset-0 z-20" onClick={() => setOpen(false)} aria-hidden="true" />
          <div className="absolute bottom-full left-0 z-30 mb-1.5 w-60 max-h-64 overflow-y-auto rounded-xl border border-border bg-card shadow-lg p-1 animate-in fade-in-0 zoom-in-95 duration-150" role="menu">
            <button
              type="button"
              role="menuitem"
              onClick={() => { onChange(null); setOpen(false); }}
              className={cn(
                "flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs transition-colors",
                value === null ? "bg-primary/10 text-primary" : "hover:bg-muted/60 text-muted-foreground"
              )}
            >
              <span className={cn("w-1.5 h-1.5 rounded-full shrink-0", value === null ? "bg-primary" : "bg-transparent")} />
              <span>全书</span>
            </button>
            {sections.map((s) => (
              <button
                key={s.id}
                type="button"
                onClick={() => { onChange(s.id === value ? null : s.id); setOpen(false); }}
                className={cn(
                  "flex w-full items-center gap-2 rounded-lg px-2.5 py-2 text-left text-xs transition-colors",
                  s.id === value ? "bg-primary/10 text-primary" : "hover:bg-muted/60 text-muted-foreground"
                )}
              >
                <span className={cn("w-1.5 h-1.5 rounded-full shrink-0", s.id === value ? "bg-primary" : "bg-transparent")} />
                <span className="truncate">{s.title}</span>
              </button>
            ))}
          </div>
        </>
      )}
    </div>
  );
}
