"use client";

import { useAuth } from "@/lib/auth-context";
import { useRouter, usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import Link from "next/link";
import {
  LayoutDashboard,
  Users,
  FileText,
  Settings,
  Menu,
  Sun,
  Moon,
  Inbox,
  Ticket,
} from "lucide-react";
import { useTheme } from "next-themes";
import { Spinner } from "@/components/ui/spinner";

const navItems = [
  {
    href: "/admin",
    label: "仪表盘",
    icon: LayoutDashboard,
  },
  {
    href: "/admin/users",
    label: "用户管理",
    icon: Users,
  },
  {
    href: "/admin/documents",
    label: "文档管理",
    icon: FileText,
  },
  {
    href: "/admin/hub",
    label: "广场审核",
    icon: Inbox,
  },
  {
    href: "/admin/billing",
    label: "计费与激活码",
    icon: Ticket,
  },
  {
    href: "/admin/system",
    label: "系统监控",
    icon: Settings,
  },
];

export default function AdminLayout({ children }: { children: React.ReactNode }) {
  const { user, loading } = useAuth();
  const router = useRouter();
  const pathname = usePathname();
  const { theme, setTheme } = useTheme();

  // 后端健康探针 — Topbar 状态点反映真实连通性（取代硬编码「系统正常」）
  const [health, setHealth] = useState<"checking" | "ok" | "fail">("checking");
  useEffect(() => {
    let cancelled = false;
    const check = () =>
      fetch(`${process.env.NEXT_PUBLIC_API_BASE ?? "/api"}/health/ping`)
        .then((r) => { if (!cancelled) setHealth(r.ok ? "ok" : "fail"); })
        .catch(() => { if (!cancelled) setHealth("fail"); });
    check();
    const t = setInterval(check, 60_000);
    return () => { cancelled = true; clearInterval(t); };
  }, []);

  useEffect(() => {
    if (!loading && (!user || user.role !== "ADMIN")) {
      router.replace("/");
    }
  }, [user, loading, router]);

  if (loading) {
    return (
      <div className="flex h-screen items-center justify-center bg-background">
        <Spinner className="h-8 w-8" />
      </div>
    );
  }

  if (!user || user.role !== "ADMIN") return null;

  return (
    <div className="flex min-h-screen bg-background">
      {/* Sidebar */}
      <aside className="fixed inset-y-0 left-0 z-10 flex w-[240px] flex-col border-r border-border bg-background">
        {/* Brand */}
        <div className="flex items-center gap-2.5 border-b border-border px-5 py-4">
          <div className="flex h-8 w-8 items-center justify-center rounded-md bg-primary text-sm font-bold text-primary-foreground">
            E
          </div>
          <div>
            <div className="text-[15px] font-semibold text-foreground">EduMerge</div>
            <div className="text-[11px] text-muted-foreground">管理端</div>
          </div>
        </div>

        {/* Nav */}
        <nav className="flex-1 space-y-0.5 px-4 py-5">
          <div className="mb-2 px-2 text-[11px] font-medium uppercase tracking-widest text-muted-foreground">
            概览
          </div>
          {navItems.slice(0, 1).map((item) => (
            <Link
              key={item.href}
              href={item.href}
              className={`flex items-center gap-2.5 rounded-md px-2.5 py-2 text-[13px] transition-colors ${
                pathname === item.href
                  ? "bg-primary/10 font-semibold text-primary"
                  : "text-muted-foreground hover:bg-muted hover:text-foreground"
              }`}
            >
              <item.icon className="h-[18px] w-[18px] shrink-0" />
              {item.label}
            </Link>
          ))}

          <div className="mb-2 mt-4 px-2 text-[11px] font-medium uppercase tracking-widest text-muted-foreground">
            管理
          </div>
          {navItems.slice(1, 3).map((item) => (
            <Link
              key={item.href}
              href={item.href}
              className={`flex items-center gap-2.5 rounded-md px-2.5 py-2 text-[13px] transition-colors ${
                pathname.startsWith(item.href)
                  ? "bg-primary/10 font-semibold text-primary"
                  : "text-muted-foreground hover:bg-muted hover:text-foreground"
              }`}
            >
              <item.icon className="h-[18px] w-[18px] shrink-0" />
              {item.label}
            </Link>
          ))}

          <div className="mb-2 mt-4 px-2 text-[11px] font-medium uppercase tracking-widest text-muted-foreground">
            运维
          </div>
          {navItems.slice(3).map((item) => (
            <Link
              key={item.href}
              href={item.href}
              className={`flex items-center gap-2.5 rounded-md px-2.5 py-2 text-[13px] transition-colors ${
                pathname.startsWith(item.href)
                  ? "bg-primary/10 font-semibold text-primary"
                  : "text-muted-foreground hover:bg-muted hover:text-foreground"
              }`}
            >
              <item.icon className="h-[18px] w-[18px] shrink-0" />
              {item.label}
            </Link>
          ))}
        </nav>

        {/* Footer */}
        <div className="border-t border-border px-5 py-4">
          <Link href="/" className="flex items-center gap-2.5 rounded-md px-2.5 py-2 text-[13px] text-muted-foreground hover:bg-muted hover:text-foreground transition-colors">
            <Menu className="h-[18px] w-[18px]" />
            返回学习端
          </Link>
          <div className="mt-3 flex items-center gap-2.5 px-2.5">
            <div className="flex h-8 w-8 items-center justify-center rounded-md bg-primary/15 text-xs font-semibold text-primary">
              {user.displayName?.charAt(0) ?? user.username.charAt(0).toUpperCase()}
            </div>
            <div>
              <div className="text-[13px] font-medium text-foreground">
                {user.displayName ?? user.username}
              </div>
              <div className="text-[11px] text-muted-foreground">超级管理员</div>
            </div>
          </div>
        </div>
      </aside>

      {/* Main */}
      <div className="ml-[240px] flex flex-1 flex-col">
        {/* Topbar */}
        <header className="sticky top-0 z-5 flex h-14 items-center justify-between border-b border-border bg-card px-6">
          <div className="flex items-center gap-3">
            <h1 className="text-base font-semibold text-foreground">
              {navItems.find((n) => pathname === n.href || (n.href !== "/admin" && pathname.startsWith(n.href)))?.label ?? "管理端"}
            </h1>
            {/* h1 已含当前页名 — 原面包屑重复渲染同名，去重为区域标注 */}
            <span className="rounded bg-muted px-1.5 py-0.5 text-[11px] font-medium uppercase tracking-widest text-muted-foreground">
              Admin
            </span>
          </div>
          <div className="flex items-center gap-4">
            <div className="flex items-center gap-1.5 text-xs text-muted-foreground">
              <span
                className={
                  health === "ok"
                    ? "h-[7px] w-[7px] rounded-full bg-accent-positive"
                    : health === "fail"
                      ? "h-[7px] w-[7px] rounded-full bg-destructive"
                      : "h-[7px] w-[7px] rounded-full bg-muted-foreground/40"
                }
              />
              {health === "ok" ? "后端正常" : health === "fail" ? "后端连接失败" : "检测中"}
            </div>
            <button
              onClick={() => setTheme(theme === "dark" ? "light" : "dark")}
              className="flex h-[34px] w-[34px] items-center justify-center rounded-md border border-border bg-card text-muted-foreground transition-colors hover:bg-muted"
              aria-label="切换深色模式"
            >
              {theme === "dark" ? (
                <Sun className="h-4 w-4" />
              ) : (
                <Moon className="h-4 w-4" />
              )}
            </button>
          </div>
        </header>

        {/* Content */}
        <main className="flex-1 p-6">
          <div className="mx-auto max-w-[1400px]">{children}</div>
        </main>
      </div>
    </div>
  );
}
