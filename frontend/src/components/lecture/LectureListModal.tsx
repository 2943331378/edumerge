"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { FileText, Loader2, Pencil, Play, RefreshCw, Trash2, X } from "lucide-react";
import { toast } from "sonner";
import { deleteLecture, listLectures, renameLecture, streamLectureGeneration, type LectureSummary } from "@/lib/lecture";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { useRenameDialog } from "@/hooks/useRenameDialog";
import { useModalAccessibility } from "@/hooks/useModalAccessibility";

interface LectureListModalProps {
  docId: number;
  onClose: () => void;
  onOpen: (lectureId: number) => void;
}

export function LectureListModal({ docId, onClose, onOpen }: LectureListModalProps) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const { askRename, dialog: renameDialog } = useRenameDialog();
  const [items, setItems] = useState<LectureSummary[] | null>(null);
  const [loading, setLoading] = useState(true);
  const [resumingId, setResumingId] = useState<number | null>(null);
  const modalRef = useRef<HTMLDivElement>(null);
  useModalAccessibility(modalRef, onClose);

  useEffect(() => {
    let cancelled = false;
    listLectures(docId)
      .then((data) => {
        if (!cancelled) setItems(data);
      })
      .catch((e) => {
        if (!cancelled) toast.error(e instanceof Error ? e.message : "加载讲解文稿失败");
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [docId]);

  const renameItem = useCallback(async (item: LectureSummary) => {
    const title = await askRename(item.title, {
      title: "重命名讲解文稿",
      description: "修改后的标题会显示在播放器与文稿列表中。",
    });
    if (!title || title === item.title) return;
    try {
      await renameLecture(item.id, title);
      setItems((prev) =>
        prev ? prev.map((x) => (x.id === item.id ? { ...x, title } : x)) : prev,
      );
      toast.success("已重命名");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "重命名失败");
    }
  }, [askRename]);

  const deleteItem = useCallback(async (item: LectureSummary) => {
    const confirmed = await confirm({
      title: "删除讲解文稿",
      description: `确定删除「${item.title}」？此操作不可恢复。`,
      confirmLabel: "删除",
      destructive: true,
    });
    if (!confirmed) return;
    try {
      await deleteLecture(item.id);
      setItems((prev) => prev?.filter((x) => x.id !== item.id) ?? prev);
      toast.success("已删除");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "删除失败");
    }
  }, [confirm]);

  const resumeItem = useCallback((item: LectureSummary) => {
    if (resumingId) return;
    setResumingId(item.id);
    streamLectureGeneration(item.id, {
      onDone: async (result) => {
        setResumingId(null);
        try {
          const latest = await listLectures(docId);
          setItems(latest);
        } catch {}
        toast.success("继续生成完成");
        onOpen(result.lectureId);
      },
      onError: (message) => {
        setResumingId(null);
        toast.error(message);
      },
    });
  }, [docId, onOpen, resumingId]);

  const statusDot = (status: LectureSummary["status"]) => {
    const base = "h-1.5 w-1.5 shrink-0 rounded-full ";
    switch (status) {
      case "COMPLETE": return base + "bg-lime-500";
      case "PARTIAL": return base + "bg-amber-500";
      case "FAILED": return base + "bg-destructive";
      case "DRAFTED": return base + "bg-muted-foreground/40";
      default: return base + "bg-primary animate-pulse";
    }
  };

  const statusLabel = (status: LectureSummary["status"]) =>
    status === "COMPLETE" ? "已完成"
      : status === "PARTIAL" ? "部分失败"
      : status === "FAILED" ? "失败"
      : status === "DRAFTED" ? "待生成" : "生成中";

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4 backdrop-blur-[2px]" role="dialog" aria-modal="true">
      <div
        ref={modalRef}
        tabIndex={-1}
        className="flex h-full max-h-[80vh] w-full max-w-lg flex-col overflow-hidden rounded-2xl border border-border/40 bg-card shadow-lg outline-none animate-card-enter"
      >
        <div className="flex shrink-0 items-center justify-between border-b border-border/40 px-4 py-3">
          <div className="flex items-center gap-2">
            <FileText className="h-4 w-4 text-primary" />
            <h3 className="font-brand-heading text-base font-semibold">我的讲解文稿</h3>
          </div>
          <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={onClose} aria-label="关闭">
            <X className="h-4 w-4" />
          </Button>
        </div>
        <div className="min-h-0 flex-1 overflow-y-auto p-3">
          {loading ? (
            <div className="flex h-full min-h-40 items-center justify-center">
              <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
            </div>
          ) : !items || items.length === 0 ? (
            <div className="flex h-full min-h-40 flex-col items-center justify-center gap-2 text-center">
              <FileText className="h-6 w-6 text-muted-foreground/40" />
              <p className="text-sm text-muted-foreground">还没有讲解文稿。先生成讲解路线，再生成正文讲解。</p>
            </div>
          ) : (
            <div className="space-y-2">
              {items.map((item) => (
                <div key={item.id} className="flex items-center gap-3 rounded-xl border border-border/40 bg-card/60 p-3 transition-[transform,background-color,border-color] duration-150 hover:bg-accent/40 active:scale-[0.99]">
                  <div className="min-w-0 flex-1">
                    <p className="truncate text-sm font-semibold">{item.title}</p>
                    <p className="mt-0.5 flex flex-wrap items-center gap-1.5 text-[11px] tabular-nums text-muted-foreground">
                      <span className="flex items-center gap-1">
                        <span className={statusDot(item.status)} aria-hidden="true" />
                        <span>{statusLabel(item.status)}</span>
                      </span>
                      <span>·</span>
                      <span>{item.totalScenes} 场景</span>
                      <span>·</span>
                      <span>{item.targetMinutes} 分钟</span>
                      {item.createdAt && (
                        <>
                          <span>·</span>
                          <span>{item.createdAt.slice(0, 16).replace("T", " ")}</span>
                        </>
                      )}
                    </p>
                  </div>
                  {item.status !== "COMPLETE" && (
                    <Button
                      variant="ghost"
                      size="sm"
                      className="max-md:h-11 max-md:w-11"
                      onClick={() => resumeItem(item)}
                      disabled={resumingId === item.id}
                      aria-label="继续生成"
                      title="继续生成"
                    >
                      {resumingId === item.id ? (
                        <Loader2 className="h-4 w-4 animate-spin" />
                      ) : (
                        <RefreshCw className="h-4 w-4" />
                      )}
                    </Button>
                  )}
                  <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => onOpen(item.id)} aria-label="打开">
                    <Play className="h-4 w-4" />
                  </Button>
                  <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11" onClick={() => renameItem(item)} aria-label="重命名">
                    <Pencil className="h-4 w-4" />
                  </Button>
                  <Button variant="ghost" size="sm" className="max-md:h-11 max-md:w-11 text-destructive hover:text-destructive" onClick={() => deleteItem(item)} aria-label="删除">
                    <Trash2 className="h-4 w-4" />
                  </Button>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
      {confirmDialog}
      {renameDialog}
    </div>
  );
}
