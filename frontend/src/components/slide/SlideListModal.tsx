"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { X, FileText, Loader2, Play, AlertTriangle, Pencil, Trash2 } from "lucide-react";
import { toast } from "sonner";
import { request } from "@/lib/api";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { useRenameDialog } from "@/hooks/useRenameDialog";
import { useModalAccessibility } from "@/hooks/useModalAccessibility";

interface SlideListItem {
  id: number;
  docId: number;
  title: string;
  status: string;
  totalPages: number;
  createdAt: string | null;
}

interface SlideListModalProps {
  docId: number;
  onClose: () => void;
  onOpen: (slideId: number) => void;
}

/** 演示文稿列表 — 已生成的文稿可再次打开 */
export function SlideListModal({ docId, onClose, onOpen }: SlideListModalProps) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const { askRename, dialog: renameDialog } = useRenameDialog();
  const [items, setItems] = useState<SlideListItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const modalRef = useRef<HTMLDivElement>(null);
  useModalAccessibility(modalRef, onClose);

  const load = useCallback(() => {
    setError(null);
    request<SlideListItem[]>(`/slides/list?docId=${docId}`)
      .then(setItems)
      .catch((e) => setError(e instanceof Error ? e.message : "加载失败"));
  }, [docId]);

  useEffect(load, [load]);

  const renameItem = useCallback(async (item: SlideListItem) => {
    const title = await askRename(item.title, {
      title: "重命名演示文稿",
      description: "修改后的标题会显示在播放器与文稿列表中。",
    });
    if (!title || title === item.title) return;
    request<void>(`/slides/${item.id}`, {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ title }),
    })
      .then(() => {
        setItems((list) => list?.map((x) => (x.id === item.id ? { ...x, title } : x)) ?? null);
        toast.success("已重命名");
      })
      .catch((e) => toast.error(e instanceof Error ? e.message : "重命名失败"));
  }, [askRename]);

  const deleteItem = useCallback(async (item: SlideListItem) => {
    const confirmed = await confirm({
      title: "删除演示文稿",
      description: `确定删除「${item.title}」？此操作不可恢复。`,
      confirmLabel: "删除",
      destructive: true,
    });
    if (!confirmed) return;
    request<void>(`/slides/${item.id}`, { method: "DELETE" })
      .then(() => {
        setItems((list) => list?.filter((x) => x.id !== item.id) ?? null);
        toast.success("已删除");
      })
      .catch((e) => toast.error(e instanceof Error ? e.message : "删除失败"));
  }, [confirm]);

  const statusDot = (s: string) => {
    const base = "h-1.5 w-1.5 shrink-0 rounded-full ";
    switch (s) {
      case "COMPLETE": return base + "bg-lime-500";
      case "PARTIAL": return base + "bg-amber-500";
      case "FAILED": return base + "bg-destructive";
      default: return base + "bg-primary animate-pulse";
    }
  };
  const statusLabel = (s: string) =>
    s === "COMPLETE" ? "已完成" : s === "PARTIAL" ? "部分失败" : s === "FAILED" ? "失败" : "生成中";

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 backdrop-blur-[2px]" role="dialog" aria-modal="true">
      <div
        ref={modalRef}
        tabIndex={-1}
        className="w-full max-w-md rounded-2xl border border-border/40 bg-card p-5 shadow-lg outline-none animate-card-enter"
      >
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <FileText className="h-4 w-4 text-primary" />
            <h3 className="font-brand-heading text-base font-semibold">我的演示文稿</h3>
          </div>
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={onClose} aria-label="关闭">
            <X className="h-4 w-4" />
          </Button>
        </div>

        <div className="mt-4 max-h-[50vh] space-y-2 overflow-y-auto pr-1">
          {error && (
            <div className="flex flex-col items-center gap-2 rounded-lg border border-destructive/30 p-4 text-center">
              <p className="text-xs text-destructive">{error}</p>
              <Button variant="outline" size="sm" className="max-md:h-11" onClick={load}>重试</Button>
            </div>
          )}
          {!error && items === null && (
            <div className="flex items-center justify-center py-8">
              <Loader2 className="h-5 w-5 animate-spin text-primary" />
            </div>
          )}
          {!error && items?.length === 0 && (
            <div className="flex flex-col items-center gap-2 py-8 text-center">
              <FileText className="h-8 w-8 text-muted-foreground/40" />
              <p className="font-brand-heading text-sm font-semibold text-foreground">还没有演示文稿</p>
              <p className="max-w-[240px] text-xs text-muted-foreground">把这份讲义做成可播放、带动画的讲解演示文稿</p>
            </div>
          )}
          {items?.map((item) => (
            <div key={item.id} className="group flex items-center gap-3 rounded-xl border border-border/40 bg-card/70 px-3 py-2.5 transition-[transform,background-color,border-color] duration-150 hover:bg-accent/40 active:scale-[0.99]">
              {/* 页码胶囊: 衬线赤陶数字 */}
              <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-secondary font-brand-heading text-sm font-semibold tabular-nums text-primary">
                {item.totalPages}
              </span>
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-medium">{item.title}</p>
                <p className="mt-0.5 flex items-center gap-1.5 text-[11px] tabular-nums text-muted-foreground">
                  <span className="flex items-center gap-1">
                    <span className={statusDot(item.status)} aria-hidden="true" />
                    <span>{statusLabel(item.status)}</span>
                  </span>
                  <span>·</span>
                  <span>{item.totalPages} 页</span>
                  {item.createdAt && (
                    <>
                      <span>·</span>
                      <span>{item.createdAt.slice(0, 16).replace("T", " ")}</span>
                    </>
                  )}
                  {item.status === "PARTIAL" && <AlertTriangle className="h-3 w-3 text-amber-500" />}
                </p>
              </div>
              <div className="flex shrink-0 items-center gap-0.5 opacity-100 transition-opacity md:opacity-0 md:group-hover:opacity-100">
                <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => renameItem(item)} aria-label="重命名">
                  <Pencil className="h-3.5 w-3.5 text-muted-foreground" />
                </Button>
                <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11 text-destructive hover:text-destructive" onClick={() => deleteItem(item)} aria-label="删除">
                  <Trash2 className="h-3.5 w-3.5" />
                </Button>
                <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => onOpen(item.id)} aria-label="打开">
                  <Play className="h-4 w-4" />
                </Button>
              </div>
            </div>
          ))}
        </div>
      </div>
      {confirmDialog}
      {renameDialog}
    </div>
  );
}
