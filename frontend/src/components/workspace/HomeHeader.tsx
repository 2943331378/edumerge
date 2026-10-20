"use client";

import { BrandMark } from "@/components/BrandMark";
import { Button } from "@/components/ui/button";
import { ThemeToggle } from "@/components/theme-toggle";
import { ExamModeToggle } from "@/components/ExamModeToggle";
import { NotificationBell } from "@/components/NotificationBell";
import { Menu, PanelLeftClose, MessageSquare, SlidersHorizontal, User } from "lucide-react";
import type { SessionRecord } from "@/lib/api";

interface HomeHeaderProps {
  activeSession: SessionRecord | null;
  studyMode: string;
  examTrack: string | null;
  collapsed: boolean;
  displayName: string;
  onToggleCollapsed: () => void;
  onStudyModeChange: (mode: string) => void;
  onExamTrackChange: (track: string) => void;
  onOpenTutor: () => void;
  onOpenModelSettings: () => void;
  onOpenDashboard: () => void;
}

/** 工作区顶栏：文档名、模式切换、通知、主题、AI 入口与学习概况。 */
export function HomeHeader({
  activeSession,
  studyMode,
  examTrack,
  collapsed,
  displayName,
  onToggleCollapsed,
  onStudyModeChange,
  onExamTrackChange,
  onOpenTutor,
  onOpenModelSettings,
  onOpenDashboard,
}: HomeHeaderProps) {
  return (
<header className="relative z-30 flex items-center justify-between px-3 md:px-4 py-2 border-b border-border/50 bg-background/50 backdrop-blur shrink-0">
  <div className="flex items-center gap-2 md:gap-3">
    <button
      type="button"
      className="md:hidden h-8 w-8 inline-flex items-center justify-center rounded-lg hover:bg-muted transition-colors"
      onClick={onToggleCollapsed}
      title="菜单"
      aria-label={collapsed ? "打开侧边栏菜单" : "关闭侧边栏菜单"}
    >
      {collapsed ? <Menu className="h-4 w-4" /> : <PanelLeftClose className="h-4 w-4" />}
    </button>
    {/* 品牌标（移动端专用：桌面端由侧栏 Logo 承担，避免重复） */}
    <div className="hidden sm:block md:hidden">
      <BrandMark variant="header" />
    </div>
    <div>
      {activeSession ? (
        <p className="text-xs font-brand-heading text-muted-foreground truncate max-w-[140px] md:max-w-[240px]">
          {activeSession.fileName ?? activeSession.title}
        </p>
      ) : (
        <p className="text-[11px] font-medium text-muted-foreground/60 hidden sm:block">
          学习工作区
        </p>
      )}
    </div>
    {activeSession && (
      <ExamModeToggle
        studyMode={studyMode}
        examTrack={examTrack}
        onModeChange={(mode) => onStudyModeChange(mode)}
        onTrackChange={(track) => onExamTrackChange(track)}
      />
    )}
  </div>
  <div className="flex items-center gap-1">
    <NotificationBell />
    <Button
      variant="ghost"
      size="icon"
      className="h-8 w-8 rounded-lg"
      onClick={onOpenTutor}
      title="AI 对话助手"
      aria-label="AI 对话助手"
    >
      <MessageSquare className="h-4 w-4" />
    </Button>
    <Button
      variant="ghost"
      size="icon"
      className="h-8 w-8 rounded-lg"
      onClick={onOpenModelSettings}
      title="AI 模型设置"
      aria-label="AI 模型设置"
    >
      <SlidersHorizontal className="h-4 w-4" />
    </Button>
    <ThemeToggle />

    {/* User menu → 学习概况 */}
    <button
      type="button"
      onClick={onOpenDashboard}
      className="flex items-center gap-1.5 rounded-lg px-2 py-1 text-[11px] text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
      title="学习概况"
      aria-label="学习概况"
    >
      <User className="h-3.5 w-3.5" />
      <span className="hidden sm:inline max-w-[120px] truncate">
        {displayName}
      </span>
    </button>
  </div>
</header>
  );
}
