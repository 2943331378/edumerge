"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { cn } from "@/lib/utils";
import { NavRailSection, ShellFooter } from "@/components/shell/NavRail";
import { useShell } from "@/components/shell/shell-context";
import { StateBlock } from "@/components/ui/state-block";
import { listSubjects, type SubjectRecord } from "@/lib/api";
import { GraduationCap, Globe, Plus, BookOpen, Sparkles, BarChart3 } from "lucide-react";

/** 桌面端视图侧栏通用容器（移动端隐藏 — 移动端由各页自有 header 承担导航） */
function ViewSidebar({ children }: { children: React.ReactNode }) {
  const { collapsed } = useShell();
  return (
    <aside
      className={cn(
        "app-sidebar hidden md:flex h-full flex-col shrink-0 overflow-hidden border-r border-border",
        "bg-card/80 backdrop-blur-md",
        "transition-all duration-300 ease-in-out",
        collapsed ? "w-[64px]" : "w-[260px]",
      )}
    >
      {children}
    </aside>
  );
}

/** 视图说明卡（侧栏内容区的轻量占位，避免空荡） */
function ViewHint({ icon, title, desc }: { icon: React.ReactNode; title: string; desc: string }) {
  return (
    <div className="mx-3 rounded-xl bg-muted/40 border border-border/50 px-3 py-2.5">
      <div className="flex items-center gap-2 text-xs font-medium text-foreground/80">
        <span className="text-primary">{icon}</span>
        {title}
      </div>
      <p className="mt-1 text-[11px] leading-relaxed text-muted-foreground/70">{desc}</p>
    </div>
  );
}

/** 学科空间视图侧栏 — 学科快捷列表 + 新建入口 */
export function SubjectSidebarContent({ activeId }: { activeId?: number }) {
  const { collapsed } = useShell();
  const router = useRouter();
  const [subjects, setSubjects] = useState<SubjectRecord[]>([]);
  const [error, setError] = useState(false);
  const [reloadToken, setReloadToken] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setError(false);
    listSubjects()
      .then((s) => { if (!cancelled) setSubjects(s); })
      .catch(() => { if (!cancelled) setError(true); });
    return () => { cancelled = true; };
  }, [reloadToken]);

  return (
    <ViewSidebar>
      <NavRailSection />
      <div className="flex-1 min-h-0 overflow-y-auto px-2 py-2">
        {!collapsed && error && (
          <StateBlock
            compact
            variant="error"
            title="学科列表加载失败"
            onRetry={() => setReloadToken((t) => t + 1)}
          />
        )}
        {!collapsed && !error && subjects.length > 0 && (
          <>
            <p className="px-3 pb-1 text-[11px] font-medium uppercase tracking-wider text-muted-foreground/60">
              我的学科
            </p>
            {subjects.map((s) => (
              <button
                key={s.id}
                type="button"
                onClick={() => router.push(`/subjects/${s.id}`)}
                className={cn(
                  "w-full flex items-center gap-2 rounded-lg px-3 py-1.5 text-sm transition-all text-left",
                  activeId === s.id
                    ? "bg-primary/10 text-primary ring-1 ring-primary/20"
                    : "text-muted-foreground hover:bg-muted/60 hover:text-foreground",
                )}
              >
                <span className="h-2.5 w-2.5 rounded shrink-0" style={{ backgroundColor: s.color || "#c2410c" }} />
                <span className="flex-1 min-w-0 truncate">{s.name}</span>
                <span className="text-[11px] text-muted-foreground/50 tabular-nums">{s.documentCount}</span>
              </button>
            ))}
            <button
              type="button"
              onClick={() => {
                try { sessionStorage.setItem("edumerge_subject_action", "new"); } catch { /* ignore */ }
                router.push("/subjects");
              }}
              className="mt-1 w-full flex items-center gap-2 rounded-lg px-3 py-1.5 text-xs text-muted-foreground hover:bg-muted/60 hover:text-foreground transition-all"
            >
              <Plus className="h-3.5 w-3.5" /> 新建学科
            </button>
          </>
        )}
        {!collapsed && !error && subjects.length === 0 && (
          <ViewHint
            icon={<GraduationCap className="h-4 w-4" />}
            title="学科空间"
            desc="把多份文档组织成一门课：统一出题、统一进度、跨文档对话。"
          />
        )}
        {collapsed && (
          <span className="flex justify-center text-muted-foreground/50"><GraduationCap className="h-4 w-4" /></span>
        )}
      </div>
      <ShellFooter />
    </ViewSidebar>
  );
}

/** 资料广场视图侧栏 — AI 生成快捷入口 + 说明 */
export function HubSidebarContent() {
  const { collapsed } = useShell();
  const router = useRouter();

  return (
    <ViewSidebar>
      <NavRailSection />
      <div className="flex-1 min-h-0 overflow-y-auto px-2 py-2 flex flex-col gap-2">
        {!collapsed ? (
          <>
            <ViewHint
              icon={<Globe className="h-4 w-4" />}
              title="资料广场"
              desc="官方公开资料 + 用户共建（审核上架），一键加入学科即可学习。"
            />
            <button
              type="button"
              onClick={() => {
                try { sessionStorage.setItem("edumerge_hub_tab", "ai"); } catch { /* ignore */ }
                router.push("/hub");
              }}
              className="mx-3 flex items-center gap-2 rounded-xl border border-primary/30 bg-primary/5 px-3 py-2 text-xs text-primary hover:bg-primary/10 transition-all"
            >
              <Sparkles className="h-4 w-4" />
              AI 生成学习资料
            </button>
          </>
        ) : (
          <span className="flex justify-center text-muted-foreground/50"><Globe className="h-4 w-4" /></span>
        )}
      </div>
      <ShellFooter />
    </ViewSidebar>
  );
}

/** 数据看板视图侧栏 — 轻量占位（看板内容在主区） */
export function DashboardSidebarContent() {
  const { collapsed } = useShell();

  return (
    <ViewSidebar>
      <NavRailSection />
      <div className="flex-1 min-h-0 overflow-y-auto px-2 py-2">
        {!collapsed ? (
          <ViewHint
            icon={<BarChart3 className="h-4 w-4" />}
            title="数据看板"
            desc="学习时长、测验成绩与知识掌握度的个人数据资产总览。"
          />
        ) : (
          <span className="flex justify-center text-muted-foreground/50"><BarChart3 className="h-4 w-4" /></span>
        )}
      </div>
      <ShellFooter />
    </ViewSidebar>
  );
}

/** 学习视图侧栏说明（主页文档树由 AppSidebar 渲染，此处仅导航提示） */
export function StudyHintIcon() {
  return <BookOpen className="h-4 w-4" />;
}
