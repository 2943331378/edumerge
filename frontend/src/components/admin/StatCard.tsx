"use client";

import { TrendingUp, TrendingDown, Minus } from "lucide-react";

interface StatCardProps {
  label: string;
  value: string | number;
  change?: { value: string; direction: "up" | "down" | "neutral" };
  icon?: React.ReactNode;
}

export function StatCard({ label, value, change, icon }: StatCardProps) {
  return (
    <div className="rounded-[10px] border border-border bg-card p-5 shadow-sm">
      <div className="mb-1.5 flex items-center justify-between">
        <span className="text-xs text-muted-foreground tracking-wide">{label}</span>
        {icon && <span className="text-muted-foreground/60">{icon}</span>}
      </div>
      <div className="text-[28px] font-bold leading-tight tabular-nums text-foreground">
        {value}
      </div>
      {change && (
        <div
          className={`mt-1.5 flex items-center gap-1 text-xs ${
            change.direction === "up"
              ? "text-emerald-500"
              : change.direction === "down"
                ? "text-red-500"
                : "text-muted-foreground"
          }`}
        >
          {change.direction === "up" ? (
            <TrendingUp className="h-3 w-3" />
          ) : change.direction === "down" ? (
            <TrendingDown className="h-3 w-3" />
          ) : (
            <Minus className="h-3 w-3" />
          )}
          {change.value}
        </div>
      )}
    </div>
  );
}
