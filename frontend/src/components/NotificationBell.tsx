"use client";

import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  listNotifications, getUnreadNotificationCount, markNotificationRead, markAllNotificationsRead,
  type NotificationRecord,
} from "@/lib/api";
import { queryKeys } from "@/lib/queryKeys";
import { cn } from "@/lib/utils";
import { StateBlock } from "@/components/ui/state-block";
import { Bell, Check, Loader2 } from "lucide-react";

/** 站内通知铃铛：未读红点 + 下拉列表（审核结果等） */
export function NotificationBell() {
  const router = useRouter();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);

  const { data: unread = 0 } = useQuery({
    queryKey: queryKeys.notificationUnread,
    queryFn: getUnreadNotificationCount,
    refetchInterval: 60_000,
  });

  const {
    data: items = [],
    isLoading: loading,
    isError: error,
    refetch: refetchList,
  } = useQuery({
    queryKey: queryKeys.notifications(20),
    queryFn: () => listNotifications(20),
    enabled: open,
  });

  const refreshUnread = () => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.notificationUnread });
  };

  const loadNotifications = () => {
    void refetchList();
  };

  // 点击外部关闭
  useEffect(() => {
    if (!open) return;
    const onDocClick = (e: MouseEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener("mousedown", onDocClick);
    return () => document.removeEventListener("mousedown", onDocClick);
  }, [open]);

  // Esc 关闭
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        setOpen(false);
      }
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [open]);

  // 进出场状态机：关闭后短暂保留播出场动画（120ms），再卸载
  const [renderPanel, setRenderPanel] = useState(false);
  const [panelExiting, setPanelExiting] = useState(false);
  useEffect(() => {
    if (open) {
      setRenderPanel(true);
      setPanelExiting(false);
      return;
    }
    if (!renderPanel) return;
    setPanelExiting(true);
    const t = setTimeout(() => {
      setRenderPanel(false);
      setPanelExiting(false);
    }, 120);
    return () => clearTimeout(t);
  }, [open, renderPanel]);

  const handleOpen = () => {
    const next = !open;
    setOpen(next);
    if (next) loadNotifications();
  };

  const handleItemClick = async (n: NotificationRecord) => {
    if (!n.read) {
      try { await markNotificationRead(n.id); } catch { /* ignore */ }
      queryClient.setQueryData<NotificationRecord[]>(queryKeys.notifications(20), (prev) =>
        prev?.map((x) => (x.id === n.id ? { ...x, read: true } : x)),
      );
      refreshUnread();
    }
    if (n.link) {
      setOpen(false);
      router.push(n.link);
    }
  };

  const handleReadAll = async () => {
    try {
      await markAllNotificationsRead();
      queryClient.setQueryData<NotificationRecord[]>(queryKeys.notifications(20), (prev) =>
        prev?.map((x) => ({ ...x, read: true })),
      );
      queryClient.setQueryData(queryKeys.notificationUnread, 0);
    } catch { /* ignore */ }
  };

  return (
    <div className="relative" ref={wrapRef}>
      <button
        type="button"
        onClick={handleOpen}
        className="relative h-8 w-8 inline-flex items-center justify-center rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
        title="通知"
        aria-label={unread > 0 ? `通知（${unread} 条未读）` : "通知"}
      >
        <Bell className="h-4 w-4" />
        {unread > 0 && (
          <span className="absolute top-0.5 right-0.5 min-w-[14px] h-[14px] px-0.5 rounded-full bg-destructive text-destructive-foreground text-[9px] leading-[14px] text-center font-medium">
            {unread > 99 ? "99+" : unread}
          </span>
        )}
      </button>

      {renderPanel && (
        <div
          className={cn(
            "absolute right-0 top-10 z-50 w-[min(92vw,360px)] max-h-[70vh] rounded-xl border border-border bg-card shadow-lg flex flex-col overflow-hidden",
            panelExiting
              ? "animate-out fade-out zoom-out-95 duration-100"
              : "animate-in fade-in zoom-in-95 duration-150",
          )}
        >
          <div className="flex items-center justify-between px-3.5 py-2.5 border-b border-border/50 shrink-0">
            <span className="text-sm font-medium">通知</span>
            {unread > 0 && (
              <button
                type="button"
                onClick={handleReadAll}
                className="text-xs text-muted-foreground hover:text-foreground transition-colors inline-flex items-center gap-1"
              >
                <Check className="h-3 w-3" /> 全部已读
              </button>
            )}
          </div>
          <div className="flex-1 overflow-y-auto">
            {loading ? (
              <div className="flex items-center justify-center py-8">
                <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
              </div>
            ) : error ? (
              <StateBlock
                compact
                variant="error"
                title="通知加载失败"
                onRetry={loadNotifications}
              />
            ) : items.length === 0 ? (
              <p className="text-xs text-muted-foreground text-center py-8">暂无通知</p>
            ) : (
              items.map((n) => (
                <button
                  key={n.id}
                  type="button"
                  onClick={() => handleItemClick(n)}
                  className={cn(
                    "w-full text-left px-3.5 py-2.5 border-b border-border/30 last:border-0 transition-colors",
                    n.read ? "hover:bg-muted/40" : "bg-primary/5 hover:bg-primary/10",
                  )}
                >
                  <div className="flex items-start gap-2">
                    {!n.read && <span className="h-1.5 w-1.5 rounded-full bg-primary shrink-0 mt-1.5" />}
                    <div className="min-w-0 flex-1">
                      <p className={cn("text-xs", n.read ? "text-foreground/80" : "font-medium text-foreground")}>
                        {n.title}
                      </p>
                      {n.content && (
                        <p className="text-[11px] text-muted-foreground mt-0.5 leading-relaxed line-clamp-2">{n.content}</p>
                      )}
                      <p className="text-[10px] text-muted-foreground/60 mt-1">
                        {n.createdAt ? new Date(n.createdAt).toLocaleString("zh-CN") : ""}
                      </p>
                    </div>
                  </div>
                </button>
              ))
            )}
          </div>
        </div>
      )}
    </div>
  );
}
