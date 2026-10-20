"use client";

import { usePathname, useRouter } from "next/navigation";
import Image from "next/image";
import { cn } from "@/lib/utils";
import { ThemeToggle } from "@/components/theme-toggle";
import { useShell } from "@/components/shell/shell-context";
import {
  BookOpen,
  GraduationCap,
  Globe,
  BarChart3,
  PanelLeftClose,
  PanelLeft,
  Sparkles,
  UserRound,
} from "lucide-react";

/**
 * SPA 导航焦点管理：路由切换后把焦点交给目标页主内容区。
 * 否则旧页面持有焦点的元素被卸载后，浏览器会把焦点回退到文档开头，
 * 令 skip-to-content 链接被动聚焦而闪现。
 */
function focusMainContent() {
  const focus = () => {
    const el = document.getElementById("main-content");
    if (el) el.focus({ preventScroll: true });
  };
  // 双 rAF 等待 React 提交新页面 DOM；慢加载时由 timeout 兜底（重复聚焦幂等）
  requestAnimationFrame(() => requestAnimationFrame(focus));
  setTimeout(focus, 120);
}

/** 主导航项定义 */
const NAV_ITEMS = [
  { href: "/", label: "学习", icon: BookOpen, match: (p: string) => p === "/" },
  { href: "/subjects", label: "学科空间", icon: GraduationCap, match: (p: string) => p.startsWith("/subjects") },
  { href: "/hub", label: "资料广场", icon: Globe, match: (p: string) => p.startsWith("/hub") },
  { href: "/dashboard", label: "数据看板", icon: BarChart3, match: (p: string) => p.startsWith("/dashboard") },
  // 商业化的唯一常驻入口：用户必须先能「看见」套餐页，才有可能主动升级。
  // 标签用中性表述而非「升级 Pro」——Pro 用户点进来是查有效期，不该被当成待转化对象。
  { href: "/pricing", label: "套餐与额度", icon: Sparkles, match: (p: string) => p.startsWith("/pricing") },
] as const;

/**
 * 主导航区（Logo + 四大主视图切换）— 所有带壳页面共享。
 * 当前视图高亮；点击走客户端路由（不丢学习上下文）。
 */
export function NavRailSection({ onNavigate }: { onNavigate?: () => void }) {
  const { collapsed, toggleCollapsed } = useShell();
  const pathname = usePathname();
  const router = useRouter();

  return (
    <>
      {/* Logo 区 */}
      <div
        className={cn(
          "flex items-center gap-3 border-b border-border/50 transition-all duration-300 shrink-0",
          collapsed ? "flex-col justify-center px-2 py-3" : "px-4 py-4",
        )}
      >
        <div
          className={cn(
            "flex items-center justify-center rounded-2xl overflow-hidden shrink-0 logo-filter transition-all duration-300",
            collapsed ? "h-10 w-10" : "h-14 w-14",
          )}
        >
          <Image
            src="/logo-mark.svg"
            alt="EduMerge"
            width={116}
            height={117}
            priority
            className="h-full w-auto"
          />
        </div>
        {!collapsed && (
          <span className="text-base font-brand font-bold tracking-tight text-foreground/90 select-none">
            EduMerge
          </span>
        )}
        {!collapsed && (
          <button
            type="button"
            onClick={toggleCollapsed}
            className="ml-auto h-7 w-7 flex items-center justify-center rounded-lg text-muted-foreground hover:bg-muted hover:text-foreground transition-all"
            title="收起侧边栏"
          >
            <PanelLeftClose className="h-4 w-4" />
          </button>
        )}
      </div>

      {/* 主导航 */}
      <nav className={cn("px-2 py-2 flex flex-col gap-0.5 shrink-0", collapsed && "px-1.5 items-center")}>
        {NAV_ITEMS.map((item) => {
          const active = item.match(pathname);
          return (
            <button
              key={item.href}
              type="button"
              onClick={() => {
                if (!active) {
                  router.push(item.href);
                  focusMainContent();
                }
                onNavigate?.();
              }}
              title={collapsed ? item.label : undefined}
              className={cn(
                "flex items-center gap-2.5 rounded-xl text-sm transition-all",
                collapsed ? "h-10 w-10 justify-center" : "px-3 py-2",
                active
                  ? "bg-primary/10 text-primary font-medium ring-1 ring-primary/20"
                  : "text-muted-foreground hover:bg-muted/60 hover:text-foreground",
              )}
            >
              <item.icon className="h-4 w-4 shrink-0" />
              {!collapsed && <span>{item.label}</span>}
            </button>
          );
        })}
      </nav>

      {/* 折叠态的展开按钮（主导航下方） */}
      {collapsed && (
        <div className="px-1.5 pb-1 flex justify-center shrink-0">
          <button
            type="button"
            onClick={toggleCollapsed}
            className="h-8 w-8 flex items-center justify-center rounded-lg text-muted-foreground hover:bg-muted hover:text-foreground transition-all"
            title="展开侧边栏"
          >
            <PanelLeft className="h-4 w-4" />
          </button>
        </div>
      )}
    </>
  );
}

/** 侧栏底部（个人入口 + 主题切换 + 品牌字） */
export function ShellFooter() {
  const { collapsed } = useShell();
  const router = useRouter();

  return (
    <div
      className={cn(
        "border-t border-border/50 p-2 shrink-0",
        collapsed ? "flex flex-col items-center gap-1" : "flex items-center justify-between px-3",
      )}
    >
      {!collapsed && (
        <span className="text-xs text-muted-foreground/60 tracking-wider font-brand">
          EDUMERGE AI
        </span>
      )}
      <div className={cn("flex items-center gap-1", collapsed && "flex-col")}>
        <button
          type="button"
          onClick={() => router.push("/dashboard")}
          className={cn(
            "flex items-center justify-center rounded-lg text-muted-foreground hover:bg-muted hover:text-foreground transition-all",
            collapsed ? "h-9 w-9" : "h-8 w-8",
          )}
          title="个人中心"
        >
          <UserRound className="h-4 w-4" />
        </button>
        <ThemeToggle />
      </div>
    </div>
  );
}
