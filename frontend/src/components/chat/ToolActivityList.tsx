"use client";

import { Loader2, CheckCircle2 } from "lucide-react";
import { cn } from "@/lib/utils";

export interface ToolStep {
  toolName: string;
  title: string;
  status: "running" | "done";
  detail?: string;
}

export function ToolActivityList({ steps }: { steps: ToolStep[] }) {
  if (steps.length === 0) return null;

  return (
    <div className="flex flex-col gap-1 mb-2 py-2 px-3 rounded-lg bg-muted/50 border border-border/50">
      {steps.map((step, i) => (
        <div key={i} className="flex items-center gap-2 text-xs text-muted-foreground">
          {step.status === "running" ? (
            <Loader2 className="h-3 w-3 animate-spin text-primary shrink-0" />
          ) : (
            <CheckCircle2 className="h-3 w-3 text-emerald-500 shrink-0" />
          )}
          <span className={cn(step.status === "running" && "text-foreground")}>
            {step.status === "running" ? `正在${step.title}...` : step.title}
          </span>
          {step.status === "done" && step.detail && (
            <span className="text-muted-foreground/70 truncate max-w-[200px]">
              {step.detail}
            </span>
          )}
        </div>
      ))}
    </div>
  );
}
