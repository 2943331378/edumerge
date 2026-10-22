"use client";

import { usePathname, useRouter } from "next/navigation";
import { cn } from "@/lib/utils";
import { BookOpen, GraduationCap, Globe, BarChart3 } from "lucide-react";

const TAB_ITEMS = [
  { href: "/", label: "学习", icon: BookOpen, match: (p: string) => p === "/" },
  { href: "/subjects", label: "学科", icon: GraduationCap, match: (p: string) => p.startsWith("/subjects") },
  { href: "/hub", label: "广场", icon: Globe, match: (p: string) => p.startsWith("/hub") },
  { href: "/dashboard", label: "看板", icon: BarChart3, match: (p: string) => p.startsWith("/dashboard") },
] as const;

/** 移动端底部主导航（md 以下显示）— 与桌面侧栏 NavRail 等价 */
function MobileTabBar() {
  const pathname = usePathname();
  const router = useRouter();
  return (
    <nav className="md:hidden fixed bottom-0 inset-x-0 z-40 border-t border-border bg-card/95 backdrop-blur-md pb-[env(safe-area-inset-bottom)]">
      <div className="flex items-stretch">
        {TAB_ITEMS.map((item) => {
          const active = item.match(pathname);
          return (
            <button
              key={item.href}
              type="button"
              onClick={() => { if (!active) router.push(item.href); }}
              className={cn(
                "relative flex-1 flex flex-col items-center justify-center gap-0.5 py-2 min-h-[52px] transition-colors",
                active ? "text-primary" : "text-muted-foreground",
              )}
              aria-label={item.label}
              aria-current={active ? "page" : undefined}
            >
              {/* 激活指示条 — 切换时滑入，替代纯变色反馈 */}
              <span
                className={cn(
                  "absolute top-0 h-[2px] w-8 rounded-full bg-primary transition-all duration-300",
                  active ? "opacity-100 translate-y-0" : "opacity-0 translate-y-1",
                )}
                aria-hidden="true"
              />
              <item.icon className="h-5 w-5" />
              <span className="text-[11px] leading-none">{item.label}</span>
            </button>
          );
        })}
      </div>
    </nav>
  );
}

/**
 * 全局导航壳布局器 — 桌面端 [侧栏 | 内容区] 结构；移动端底部主导航。
 * sidebar 由各页面注入（学习页 = AppSidebar 文档树；学科页 = 学科快捷面板；…），
 * 移动端侧栏由各页面自理（主页为抽屉，其余页面保留自有 header）。
 */
export function AppShell({ sidebar, children }: { sidebar?: React.ReactNode; children: React.ReactNode }) {
  return (
    <div className="flex h-full overflow-hidden">
      {sidebar}
      <div className="flex-1 min-w-0 flex flex-col h-full pb-[52px] md:pb-0">{children}</div>
      <MobileTabBar />
    </div>
  );
}
