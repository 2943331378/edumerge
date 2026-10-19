"use client";

import dynamic from "next/dynamic";
import { LogOut, X } from "lucide-react";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { Overlay } from "@/components/ui/overlay";

const StatsDashboard = dynamic(
  () => import("@/components/StatsDashboard").then((m) => m.StatsDashboard),
  { ssr: false, loading: () => null },
);

type HomeMenuAction =
  | "upload"
  | "flashcard"
  | "quiz"
  | "knowledge-graph"
  | { type: "flashcard-doc"; docId: number };

interface HomeUserMenuUser {
  displayName?: string;
  username?: string;
  email?: string;
}

interface HomeUserMenuProps {
  open: boolean;
  user: HomeUserMenuUser | null;
  onClose: () => void;
  onAction: (action: HomeMenuAction) => void;
  onLogout: () => void;
}

/**
 * 桌面端学习概况侧边面板。
 * 移动端仍走 /dashboard 全屏页；这里只保留桌面抽屉，避免和移动端路由重复。
 */
export function HomeUserMenu({ open, user, onClose, onAction, onLogout }: HomeUserMenuProps) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  const displayName = user?.displayName ?? user?.username ?? "用户";

  return (
    <Overlay
      open={open}
      onClose={onClose}
      variant="drawer"
      label="学习概况"
      contentClassName="hidden md:flex w-[340px] max-w-[85vw] bg-card border-l border-border shadow-lg flex-col"
    >
      <div className="flex items-center justify-between px-4 py-3 border-b border-border/50">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="h-9 w-9 rounded-full bg-primary/10 flex items-center justify-center text-sm font-semibold text-primary shrink-0">
            {displayName[0] ?? "U"}
          </div>
          <div className="min-w-0">
            <p className="text-sm font-medium text-foreground truncate">{displayName}</p>
            <p className="text-[11px] text-muted-foreground truncate">{user?.email}</p>
          </div>
        </div>
        <button
          type="button"
          onClick={onClose}
          className="h-7 w-7 flex items-center justify-center rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
          aria-label="关闭学习概况"
        >
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="flex-1 overflow-y-auto">
        <StatsDashboard onAction={onAction} />
      </div>

      <div className="border-t border-border/50 p-3">
        <button
          type="button"
          role="menuitem"
          onClick={async () => {
            const ok = await confirm({
              title: "退出登录？",
              description: "学习进度已自动保存，重新登录后可继续。",
              confirmLabel: "退出",
            });
            if (ok) onLogout();
          }}
          className="flex w-full items-center justify-center gap-2 rounded-lg px-3 py-2 text-sm text-muted-foreground hover:text-destructive hover:bg-destructive/10 transition-all"
        >
          <LogOut className="h-4 w-4" />
          退出登录
        </button>
      </div>
      {confirmDialog}
    </Overlay>
  );
}
