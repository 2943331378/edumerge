"use client";

import { useEffect, useState } from "react";
import { getDocumentOutline, type OutlineSection } from "@/lib/api";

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

  useEffect(() => {
    if (!docId) { setSections([]); return; }
    let cancelled = false;
    getDocumentOutline(docId)
      .then((data) => { if (!cancelled) setSections(data.outline?.sections ?? []); })
      .catch(() => { if (!cancelled) setSections([]); });
    return () => { cancelled = true; };
  }, [docId]);

  if (!docId || sections.length === 0) return null;

  return (
    <div className="flex items-center gap-1.5 overflow-x-auto pb-1 scrollbar-none">
      <button
        type="button"
        onClick={() => onChange(null)}
        className={`shrink-0 rounded-full px-2.5 py-1 text-[11px] transition-colors duration-200 ${
          value === null
            ? "border border-primary/50 bg-primary/10 text-primary"
            : "border border-border/60 text-muted-foreground hover:text-foreground"
        }`}
      >
        全文
      </button>
      {sections.slice(0, 8).map((s) => (
        <button
          key={s.id}
          type="button"
          onClick={() => onChange(s.id === value ? null : s.id)}
          className={`shrink-0 rounded-full px-2.5 py-1 text-[11px] transition-colors duration-200 ${
            value === s.id
              ? "border border-primary/50 bg-primary/10 text-primary"
              : "border border-border/60 text-muted-foreground hover:text-foreground"
          }`}
        >
          {s.title.length > 10 ? s.title.slice(0, 10) + "…" : s.title}
        </button>
      ))}
    </div>
  );
}
