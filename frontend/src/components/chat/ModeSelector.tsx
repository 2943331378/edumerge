"use client";

const MODES = [
  { id: "EXPLAIN", label: "讲解" },
  { id: "SOCRATIC", label: "启发" },
  { id: "EXAM", label: "应试" },
] as const;

export function ModeSelector({ value, onChange }: { value: string; onChange: (m: string) => void }) {
  return (
    <div className="flex items-center gap-1.5">
      {MODES.map((m) => (
        <button
          key={m.id}
          type="button"
          onClick={() => onChange(m.id)}
          className={`rounded-full px-3 py-1 text-[11px] font-medium transition-colors duration-200 ${
            value === m.id
              ? "bg-primary text-primary-foreground"
              : "bg-muted/40 text-muted-foreground hover:bg-muted/60"
          }`}
        >
          {m.label}
        </button>
      ))}
    </div>
  );
}
