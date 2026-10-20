"use client";

import { useState, type ReactNode } from "react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { AuthProvider } from "@/lib/auth-context";
import { ThemeProvider } from "@/components/theme-provider";
import { Toaster } from "@/components/ui/sonner";

/**
 * 全局 Provider 壳（Query + Theme + Auth + Toaster）。
 * 注意：与导航壳 `@/components/shell/AppShell`（侧栏 + 内容区布局）职责不同，
 * 后者由 (main) 路由组各页面自行包裹。
 */
export function AppProviders({ children }: { children: ReactNode }) {
  // 每个浏览器会话一个 QueryClient；useState 惰性初始化，避免每次渲染重建缓存
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            staleTime: 15_000,
            retry: 1,
            refetchOnWindowFocus: false,
          },
        },
      }),
  );

  return (
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <AuthProvider>
          {children}
          <Toaster position="top-center" richColors closeButton />
        </AuthProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}
