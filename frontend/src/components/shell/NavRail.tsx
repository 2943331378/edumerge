"use client";

import { useEffect, useState } from "react";
import { usePathname, useRouter } from "next/navigation";
import Image from "next/image";
import { cn } from "@/lib/utils";
import { ThemeToggle } from "@/components/theme-toggle";
import { useShell } from "@/components/shell/shell-context";
import { useAuth } from "@/lib/auth-context";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { getBillingMe, type BillingMe } from "@/lib/billing";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  BookOpen,
  GraduationCap,
  Globe,
  BarChart3,
  PanelLeftClose,
  PanelLeft,
  Sparkles,
  UserRound,
  LogOut,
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

/** 套餐编码 → 展示名（与 plans.code 对应，未知编码统一显示 Pro） */
const PLAN_LABEL: Record<string, string> = {
  FREE: "免费版",
  PRO_MONTH: "Pro 月卡",
  PRO_QUARTER: "Pro 季卡",
  PRO_YEAR: "Pro 年卡",
  SPRINT_6M: "冲刺卡",
};

/** 到期时间格式化：无到期日视为长期有效 */
function fmtExpire(iso?: string | null): string {
  if (!iso) return "长期有效";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "长期有效";
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")} 到期`;
}

/** 侧栏底部（账户菜单 + 主题切换 + 品牌字） */
export function ShellFooter() {
  const { collapsed } = useShell();
  const router = useRouter();
  const auth = useAuth();
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const [open, setOpen] = useState(false);
  const [me, setMe] = useState<BillingMe | null>(null);

  // 每次打开都拉最新额度（额度随使用实时变化，缓存反而误导）
  useEffect(() => {
    if (!open || !auth.token) return;
    let cancelled = false;
    getBillingMe()
      .then((data) => {
        if (!cancelled) setMe(data);
      })
      .catch(() => {
        // 拿不到账户信息不影响菜单基础功能，静默降级
      });
    return () => {
      cancelled = true;
    };
  }, [open, auth.token]);

  const planLabel = me ? (PLAN_LABEL[me.planCode] ?? "Pro") : null;
  const unlimited = me?.unlimited || (me?.quota?.limit ?? 0) < 0;
  const quotaText = !me
    ? null
    : unlimited
      ? "不限"
      : me.quota
        ? `剩余 ${me.quota.remaining} / ${me.quota.limit}`
        : null;
  const displayName = auth.user?.displayName ?? auth.user?.username ?? "用户";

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
        <DropdownMenu open={open} onOpenChange={setOpen}>
          <DropdownMenuTrigger
            className={cn(
              "flex items-center justify-center rounded-lg text-muted-foreground hover:bg-muted hover:text-foreground transition-all outline-none",
              collapsed ? "h-9 w-9" : "h-8 w-8",
            )}
            title="账户"
          >
            <UserRound className="h-4 w-4" />
          </DropdownMenuTrigger>
          <DropdownMenuContent side="top" align={collapsed ? "center" : "end"} sideOffset={8} className="w-60 p-0">
            {/* 用户与档位 */}
            <div className="px-3 py-2.5 space-y-1.5">
              <p className="text-sm font-medium text-foreground truncate">{displayName}</p>
              {planLabel && (
                <span
                  className={cn(
                    "inline-flex items-center gap-1 rounded-lg border px-2 py-0.5 text-[11px] font-medium",
                    me?.planCode === "FREE"
                      ? "border-amber-500/30 bg-amber-500/10 text-amber-700 dark:text-amber-400"
                      : "border-primary/30 bg-primary/10 text-primary",
                  )}
                >
                  <Sparkles className="h-3 w-3" />
                  {planLabel}
                </span>
              )}
            </div>
            {/* 额度与有效期 */}
            {(quotaText || me?.expireAt) && (
              <>
                <DropdownMenuSeparator className="my-0" />
                <div className="px-3 py-2 space-y-1 text-xs text-muted-foreground">
                  {quotaText && (
                    <div className="flex items-center justify-between gap-3">
                      <span>今日额度</span>
                      <span className="text-foreground/80 font-medium tabular-nums">{quotaText}</span>
                    </div>
                  )}
                  {me?.expireAt && (
                    <div className="flex items-center justify-between gap-3">
                      <span>有效期</span>
                      <span className="text-foreground/80">{fmtExpire(me.expireAt)}</span>
                    </div>
                  )}
                </div>
              </>
            )}
            <DropdownMenuSeparator className="my-0" />
            <DropdownMenuItem onClick={() => router.push("/pricing")} className="px-3 py-2 text-sm">
              套餐与升级
            </DropdownMenuItem>
            <DropdownMenuItem
              className="px-3 py-2 text-sm text-destructive focus:text-destructive"
              onClick={async () => {
                const ok = await confirm({
                  title: "退出登录？",
                  description: "学习进度已自动保存，重新登录后可继续。",
                  confirmLabel: "退出",
                });
                if (ok) auth.logout();
              }}
            >
              <LogOut className="h-3.5 w-3.5 mr-1.5" />
              退出登录
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
        <ThemeToggle />
      </div>
      {confirmDialog}
    </div>
  );
}
