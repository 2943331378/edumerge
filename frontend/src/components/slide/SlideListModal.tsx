"use client";

import { useCallback, useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { X, FileText, Loader2, Play, AlertTriangle } from "lucide-react";
import { request } from "@/lib/api";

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
  const [items, setItems] = useState<SlideListItem[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(() => {
    setError(null);
    request<SlideListItem[]>(`/slides/list?docId=${docId}`)
      .then(setItems)
      .catch((e) => setError(e instanceof Error ? e.message : "加载失败"));
  }, [docId]);

  useEffect(load, [load]);

  const statusLabel = (s: string) =>
    s === "COMPLETE" ? "已完成" : s === "PARTIAL" ? "部分失败" : s === "FAILED" ? "失败" : "生成中";

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4" role="dialog" aria-modal="true">
      <div className="w-full max-w-md rounded-2xl border border-border/40 bg-background p-5 shadow-xl">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2">
            <FileText className="h-4 w-4 text-primary" />
            <h3 className="text-sm font-semibold">我的演示文稿</h3>
          </div>
          <Button variant="ghost" size="sm" onClick={onClose} aria-label="关闭">
            <X className="h-4 w-4" />
          </Button>
        </div>

        <div className="mt-4 max-h-[50vh] space-y-2 overflow-y-auto pr-1">
          {error && (
            <div className="flex flex-col items-center gap-2 rounded-lg border border-destructive/30 p-4 text-center">
              <p className="text-xs text-destructive">{error}</p>
              <Button variant="outline" size="sm" onClick={load}>重试</Button>
            </div>
          )}
          {!error && items === null && (
            <div className="flex items-center justify-center py-8">
              <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
            </div>
          )}
          {!error && items?.length === 0 && (
            <p className="py-8 text-center text-sm text-muted-foreground">还没有生成演示文稿</p>
          )}
          {items?.map((item) => (
            <div key={item.id} className="flex items-center gap-2.5 rounded-lg border border-border/40 px-3 py-2.5">
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-medium">{item.title}</p>
                <p className="mt-0.5 flex items-center gap-1.5 text-[11px] text-muted-foreground">
                  <span>{statusLabel(item.status)}</span>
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
              <Button variant="ghost" size="sm" onClick={() => onOpen(item.id)} aria-label="打开">
                <Play className="h-4 w-4" />
              </Button>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
