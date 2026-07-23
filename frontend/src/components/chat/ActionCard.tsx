"use client";

import { Button } from "@/components/ui/button";
import { FileQuestion, Layers, BookOpen, AlertTriangle } from "lucide-react";

interface ActionCardProps {
  action: string;
  targetId?: string;
}

const ACTION_CONFIG: Record<string, { label: string; icon: typeof FileQuestion }> = {
  open_quiz: { label: "去刷题", icon: FileQuestion },
  open_flashcards: { label: "去刷闪卡", icon: Layers },
  open_notes: { label: "查看笔记", icon: BookOpen },
  open_error_book: { label: "查看错题本", icon: AlertTriangle },
};

export function ActionCard({ action, targetId }: ActionCardProps) {
  const config = ACTION_CONFIG[action];
  if (!config) return null;
  const Icon = config.icon;

  return (
    <Button
      variant="outline"
      size="sm"
      className="mt-1 h-7 px-3 text-xs gap-1.5"
      onClick={() => {
        window.dispatchEvent(new CustomEvent("tutor:navigate", {
          detail: { action, targetId },
        }));
      }}
    >
      <Icon className="h-3 w-3" />
      {config.label}
    </Button>
  );
}
