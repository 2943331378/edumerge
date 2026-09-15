"use client";

import { type ReactNode } from "react";
import { AuthProvider } from "@/lib/auth-context";
import { ThemeProvider } from "@/components/theme-provider";
import { Toaster } from "@/components/ui/sonner";

/**
 * 全局 Provider 壳（Theme + Auth + Toaster）。
 * 注意：与导航壳 `@/components/shell/AppShell`（侧栏 + 内容区布局）职责不同，
 * 后者由 (main) 路由组各页面自行包裹。
 */
export function AppProviders({ children }: { children: ReactNode }) {
  return (
    <ThemeProvider>
      <AuthProvider>
        {children}
        <Toaster position="top-center" richColors closeButton />
      </AuthProvider>
    </ThemeProvider>
  );
}
