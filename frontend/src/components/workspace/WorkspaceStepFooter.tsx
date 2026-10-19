"use client";

import { Button } from "@/components/ui/button";
import { ChevronLeft, ChevronRight } from "lucide-react";

interface WorkspaceStepFooterProps {
  currentStep: number;
  totalSteps: number;
  onPrev: () => void;
  onNext: () => void;
}

/** 工作区底部步骤导航：上一步 / 当前进度 / 下一步。 */
export function WorkspaceStepFooter({
  currentStep,
  totalSteps,
  onPrev,
  onNext,
}: WorkspaceStepFooterProps) {
  return (
    <div className="flex items-center justify-between px-3 md:px-6 py-2.5 md:py-3 border-t border-border/50 bg-background/50 shrink-0">
      <Button
        variant="ghost"
        size="sm"
        className="gap-1 md:gap-1.5 rounded-xl text-sm h-9"
        onClick={onPrev}
        disabled={currentStep <= 1}
      >
        <ChevronLeft className="h-4 w-4" />
        <span className="hidden sm:inline">上一步</span>
      </Button>

      <span className="text-xs text-muted-foreground/60 tabular-nums">
        {currentStep} / {totalSteps}
      </span>

      <Button
        variant="ghost"
        size="sm"
        className="gap-1 md:gap-1.5 rounded-xl text-sm h-9"
        onClick={onNext}
        disabled={currentStep >= totalSteps}
      >
        <span className="hidden sm:inline">下一步</span>
        <ChevronRight className="h-4 w-4" />
      </Button>
    </div>
  );
}
