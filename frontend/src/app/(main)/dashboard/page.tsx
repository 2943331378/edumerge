"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";
import { Loader2 } from "lucide-react";
import { StatsDashboard } from "@/components/StatsDashboard";
import { AppShell } from "@/components/shell/AppShell";
import { DashboardSidebarContent } from "@/components/shell/view-panels";
import { useAuth } from "@/lib/auth-context";

/**
 * 数据看板页 — 纯数据展示。
 * 账户（档位/额度/退出）已收敛到侧栏底部的账户菜单（ShellFooter），
 * 页面不再重复个人中心头部，看板内容占满整个视口。
 */
export default function DashboardPage() {
  const auth = useAuth();
  const router = useRouter();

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
      <main id="main-content" tabIndex={-1} className="flex flex-col h-full outline-none">
        <StatsDashboard onAction={handleAction} />
      </main>
    </AppShell>
  );
}
