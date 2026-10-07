"use client";

import { useEffect, useRef } from "react";
import { useRouter } from "next/navigation";
import { cn } from "@/lib/utils";
import { BrandMark } from "@/components/BrandMark";
import { Button } from "@/components/ui/button";
import { ThemeToggle } from "@/components/theme-toggle";
import { StatsDashboard } from "@/components/StatsDashboard";
import { AppShell } from "@/components/shell/AppShell";
import { DashboardSidebarContent } from "@/components/shell/view-panels";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { useAuth } from "@/lib/auth-context";
import { ArrowLeft, LogOut, User, Loader2 } from "lucide-react";

export default function DashboardPage() {
  const auth = useAuth();
  const router = useRouter();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  useEffect(() => {
    if (!auth.loading && !auth.token) {
      router.replace("/login");
    }
  }, [auth.loading, auth.token, router]);

  if (auth.loading || !auth.token) {
    return (
      <div className="flex h-full items-center justify-center">
        {auth.loading && <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />}
      </div>
    );
  }

  const handleAction = (action: "upload" | "flashcard" | "quiz" | "knowledge-graph" | { type: "flashcard-doc"; docId: number }) => {
    if (action === "upload") {
      // 文件选择器触发无 URL 形态，保留 sessionStorage 待办
      sessionStorage.setItem("edumerge_pending_action", "upload");
      router.push("/");
    } else if (action === "flashcard") {
      router.push("/?step=4");
    } else if (action === "quiz") {
      router.push("/?step=5");
    } else if (action === "knowledge-graph") {
      router.push("/?graph=1");
    } else if (typeof action === "object" && action.type === "flashcard-doc") {
      router.push(`/?doc=${action.docId}&step=4`);
    }
  };

  return (
    <AppShell sidebar={<DashboardSidebarContent />}>
    <div className="flex flex-col h-full">
      {/* Header */}
      <header className="flex items-center justify-between px-4 py-2 border-b border-border/50 bg-background/50 backdrop-blur shrink-0">
        <div className="flex items-center gap-3">
          <Button
            variant="ghost"
            size="icon"
            className="h-8 w-8 rounded-lg md:hidden"
            onClick={() => router.push("/")}
            title="返回学习"
          >
            <ArrowLeft className="h-4 w-4" />
          </Button>
          {/* 品牌标（移动端专用：桌面端由侧栏 Logo 承担） */}
          <div className="md:hidden">
            <BrandMark variant="header" />
          </div>
          <span className="text-sm font-medium text-foreground/70">个人中心</span>
        </div>
        <div className="flex items-center gap-1">
          <ThemeToggle />
          {/* 当前用户纯文本展示（原为无行为假按钮，违反可点击暗示规范） */}
          <span className="flex items-center gap-1.5 rounded-lg px-2 py-1 text-[11px] text-muted-foreground" aria-label="当前用户">
            <User className="h-3.5 w-3.5" />
            <span className="hidden sm:inline max-w-[80px] truncate">
              {auth.user?.displayName ?? auth.user?.username ?? "用户"}
            </span>
          </span>
          <Button
            variant="ghost"
            size="icon"
            className="h-8 w-8 rounded-lg text-muted-foreground hover:text-destructive"
            onClick={async () => {
              const ok = await confirm({ title: "退出登录？", description: "学习进度已自动保存，重新登录后可继续。", confirmLabel: "退出" });
              if (ok) auth.logout();
            }}
            title="退出登录"
          >
            <LogOut className="h-4 w-4" />
          </Button>
        </div>
      </header>

      {/* Dashboard content */}
      <main id="main-content" tabIndex={-1} className="flex-1 min-h-0 outline-none">
        <StatsDashboard onAction={handleAction} />
      </main>

      {/* Hidden file input for upload action */}
      <input
        ref={fileInputRef}
        type="file"
        accept=".pdf,.doc,.docx,.ppt,.pptx,.txt,application/pdf,text/plain,application/msword,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation"
        className="hidden"
      />
      {confirmDialog}
    </div>
    </AppShell>
  );
}
