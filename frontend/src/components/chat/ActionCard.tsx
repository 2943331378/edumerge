"use client";

import { buttonVariants } from "@/components/ui/button";
import { FileQuestion, Layers, BookOpen, AlertTriangle } from "lucide-react";

interface ActionCardProps {
  action: string;
  targetId?: string;
  docId?: number | null;
}

const ACTION_CONFIG: Record<string, { label: string; icon: typeof FileQuestion }> = {
  open_quiz: { label: "去刷题", icon: FileQuestion },
  open_flashcards: { label: "去刷闪卡", icon: Layers },
  open_notes: { label: "查看笔记", icon: BookOpen },
  open_error_book: { label: "查看错题本", icon: AlertTriangle },
};

export function ActionCard({ action, docId }: ActionCardProps) {
  const config = ACTION_CONFIG[action];
  if (!config) return null;
  const Icon = config.icon;

  const step = action === "open_flashcards" ? 4 : action === "open_notes" ? 2 : 5;
  const params = new URLSearchParams({ step: String(step) });
  if (docId != null) params.set("doc", String(docId));
  if (action === "open_error_book") params.set("errorBook", "1");

  // 原先的 tutor:navigate 事件没有消费者。使用可刷新、键盘可达的真实学习深链。
  return (
    <a
      href={`/?${params}`}
      className={buttonVariants({ variant: "outline", size: "sm", className: "mt-1 min-h-[44px] px-3 text-xs gap-1.5" })}
    >
      <Icon className="h-3 w-3" />
      {config.label}
    </a>
  );
}
