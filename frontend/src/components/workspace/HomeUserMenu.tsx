"use client";

import { useEffect, useRef } from "react";
import dynamic from "next/dynamic";
import { LogOut, X } from "lucide-react";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";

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
  const panelRef = useRef<HTMLDivElement>(null);
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  // Escape 关闭 + 焦点陷阱
  useEffect(() => {
    if (!open || !panelRef.current) return;
    const panel = panelRef.current;
    const focusable = panel.querySelectorAll<HTMLElement>(
      'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
    );
    if (focusable.length > 0) focusable[0].focus();

    const handleKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        onClose();
        return;
      }
      if (e.key !== "Tab") return;
      const els = panel.querySelectorAll<HTMLElement>(
        'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
      );
      if (els.length === 0) return;
      const first = els[0];
      const last = els[els.length - 1];
      if (e.shiftKey && document.activeElement === first) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && document.activeElement === last) {
        e.preventDefault();
        first.focus();
      }
    };
    window.addEventListener("keydown", handleKey);
    return () => window.removeEventListener("keydown", handleKey);
  }, [open, onClose]);

  if (!open) return null;

  const displayName = user?.displayName ?? user?.username ?? "用户";

  return (
    <>
      <div className="hidden md:block fixed inset-0 z-40 bg-black/30" onClick={onClose} />
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-label="学习概况"
        className="hidden md:flex fixed right-0 top-0 bottom-0 z-50 w-[340px] max-w-[85vw] bg-card border-l border-border shadow-lg flex-col animate-in slide-in-from-right duration-200"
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
      </div>
      {confirmDialog}
    </>
  );
}
