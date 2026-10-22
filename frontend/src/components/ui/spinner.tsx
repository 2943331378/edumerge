"use client";

import { Loader2 } from "lucide-react";
import { cn } from "@/lib/utils";

/**
 * 共享加载 spinner — 全站 loading 习语统一入口（审计 F2-011）。
 * 新代码一律使用本组件，不再各处手写 Loader2 animate-spin。
 */
export function Spinner({ className }: { className?: string }) {
  return (
    <Loader2
      className={cn("h-5 w-5 animate-spin text-primary", className)}
      role="status"
      aria-label="加载中"
    />
  );
}
