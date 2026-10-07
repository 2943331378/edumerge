"use client";

import { useCallback, useEffect, useState } from "react";
import { listPendingHubDocuments, reviewHubDocument, type DocRecord } from "@/lib/api";
import { Button } from "@/components/ui/button";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { toast } from "sonner";
import { ArrowLeft, Loader2, Inbox, Check, X, ShieldCheck } from "lucide-react";

/** 资料广场审核页（管理员）— /admin/** 由后端 hasRole("ADMIN") + 前端 middleware 双重保护 */
export default function AdminHubPage() {
  const [docs, setDocs] = useState<DocRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [rejectId, setRejectId] = useState<number | null>(null);
  const [reason, setReason] = useState("");
  const [officialIds, setOfficialIds] = useState<Set<number>>(new Set());
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setDocs(await listPendingHubDocuments());
      setError("");
    } catch (e) {
      setError(e instanceof Error ? e.message : "加载失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => { load(); }, [load]);

  const toggleOfficial = (docId: number) => {
    setOfficialIds((prev) => {
      const next = new Set(prev);
      if (next.has(docId)) next.delete(docId); else next.add(docId);
      return next;
    });
  };

  const handleReview = async (docId: number, approve: boolean, rejectReason?: string) => {
    // 上架是对外可见的不可当场撤销操作，需确认；拒绝已有原因表单作为显式二次步骤
    if (approve) {
      const ok = await confirm({
        title: "通过并上架这份资料？",
        description: "上架后资料将公开展示在资料广场，所有用户可见并可直接加入学习。",
        confirmLabel: "通过上架",
      });
      if (!ok) return;
    }
    try {
      await reviewHubDocument(docId, approve, rejectReason, officialIds.has(docId));
      toast.success(approve
        ? (officialIds.has(docId) ? "已通过并标记为官方资料" : "已通过并上架")
        : "已拒绝");
      setRejectId(null);
      setReason("");
      load();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "操作失败");
    }
  };

  return (
    <div className="flex flex-col h-full">
      <header className="flex items-center justify-between px-4 py-2 border-b border-border/50 shrink-0">
        <div className="flex items-center gap-3">
          <Button variant="ghost" size="icon" className="h-8 w-8 rounded-lg" onClick={() => window.history.back()}>
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <h1 className="font-brand-heading text-lg font-semibold">资料广场审核</h1>
          <span className="text-xs text-muted-foreground">{docs.length} 条待审</span>
        </div>
      </header>

      <main className="flex-1 overflow-y-auto px-4 sm:px-8 py-6">
        <div className="max-w-3xl mx-auto flex flex-col gap-3">
          {loading ? (
            <div className="flex items-center justify-center py-16"><Loader2 className="h-6 w-6 animate-spin text-muted-foreground" /></div>
          ) : error ? (
            <p className="text-sm text-destructive text-center py-10">{error}</p>
          ) : docs.length === 0 ? (
            <div className="flex flex-col items-center justify-center py-20 gap-3">
              <Inbox className="h-10 w-10 text-muted-foreground/50" />
              <p className="text-sm text-muted-foreground">没有待审核的分享。</p>
            </div>
          ) : (
            docs.map((d) => (
              <div key={d.id} className="rounded-xl bg-card border border-border/50 shadow-sm px-4 py-3 flex flex-col gap-2">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-sm font-medium truncate">{d.fileName.replace(/\.[^.]+$/, "")}</div>
                    <div className="text-xs text-muted-foreground mt-0.5">
                      分享者 {d.ownerName || "未知"} · {d.category || "未分类"}{d.yearLabel ? ` · ${d.yearLabel}` : ""}
                    </div>
                  </div>
                  {rejectId === d.id ? (
                    <Button variant="ghost" size="icon" className="h-7 w-7 shrink-0" onClick={() => setRejectId(null)}>
                      <X className="h-4 w-4" />
                    </Button>
                  ) : (
                    <div className="flex items-center gap-1.5 shrink-0">
                      <button
                        type="button"
                        onClick={() => toggleOfficial(d.id)}
                        className={`inline-flex items-center gap-1 rounded-lg border px-2 py-1.5 text-xs transition-all ${
                          officialIds.has(d.id)
                            ? "border-blue-300 bg-blue-50 text-blue-700 dark:border-blue-800 dark:bg-blue-950/40 dark:text-blue-300"
                            : "border-border/60 text-muted-foreground hover:border-blue-300 hover:text-blue-600"
                        }`}
                        title="通过后标记为「官方」资料"
                      >
                        <ShieldCheck className="h-3.5 w-3.5" />
                        官方
                      </button>
                      <Button size="sm" className="rounded-lg gap-1" onClick={() => handleReview(d.id, true)}>
                        <Check className="h-3.5 w-3.5" /> 通过
                      </Button>
                      <Button size="sm" variant="outline" className="rounded-lg gap-1 text-destructive hover:text-destructive" onClick={() => setRejectId(d.id)}>
                        <X className="h-3.5 w-3.5" /> 拒绝
                      </Button>
                    </div>
                  )}
                </div>
                {rejectId === d.id && (
                  <div className="flex gap-2">
                    <input
                      autoFocus
                      value={reason}
                      onChange={(e) => setReason(e.target.value)}
                      placeholder="拒绝原因（将展示给分享者）"
                      className="flex-1 rounded-lg border border-border/50 bg-muted/30 px-3 py-1.5 text-xs outline-none focus:border-primary/30"
                    />
                    <Button size="sm" variant="destructive" className="rounded-lg" onClick={() => handleReview(d.id, false, reason)}>
                      确认拒绝
                    </Button>
                  </div>
                )}
              </div>
            ))
          )}
        </div>
      </main>
      {confirmDialog}
    </div>
  );
}
