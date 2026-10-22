"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth-context";
import {
  listHubDocuments, joinHubDocument, shareToHub, listMyShares, listSubjects,
  generateAiOutline, confirmAiGeneration, getAiGenerateStatus,
  getHubCategories, previewHubDocument, unpublishHubDocument,
  cancelAiGeneration, getAiQuota,
  type DocRecord, type SubjectRecord, type AiOutline, type HubPreview,
} from "@/lib/api";
import { Button } from "@/components/ui/button";
import { AppShell } from "@/components/shell/AppShell";
import { HubSidebarContent } from "@/components/shell/view-panels";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { Overlay } from "@/components/ui/overlay";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { toast } from "sonner";
import {
  ArrowLeft, Loader2, Search, Globe, Sparkles, Send, Plus, X,
  FileText, CheckCircle2, Clock, ShieldAlert, ChevronDown, GraduationCap, RefreshCw,
  Eye, Undo2, Ban, ListTree,
} from "lucide-react";

type TabKey = "hub" | "ai" | "mine";

const SOURCE_BADGE: Record<string, { label: string; cls: string }> = {
  OFFICIAL: { label: "官方", cls: "bg-blue-100 text-blue-700 dark:bg-blue-950/40 dark:text-blue-300" },
  AI_GENERATED: { label: "AI 生成", cls: "bg-violet-100 text-violet-700 dark:bg-violet-950/40 dark:text-violet-300" },
  COMMUNITY: { label: "共建", cls: "bg-emerald-100 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300" },
  UPLOAD: { label: "共建", cls: "bg-emerald-100 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300" },
};

const VISIBILITY_BADGE: Record<string, { label: string; cls: string; icon: React.ReactNode }> = {
  PUBLIC_PENDING: { label: "审核中", cls: "bg-amber-100 text-amber-700 dark:bg-amber-950/40 dark:text-amber-300", icon: <Clock className="h-3 w-3" /> },
  PUBLIC: { label: "已上架", cls: "bg-emerald-100 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300", icon: <CheckCircle2 className="h-3 w-3" /> },
  REJECTED: { label: "未通过", cls: "bg-red-100 text-red-700 dark:bg-red-950/40 dark:text-red-300", icon: <ShieldAlert className="h-3 w-3" /> },
};

export default function HubPage() {
  const auth = useAuth();
  const router = useRouter();
  const [tab, setTab] = useState<TabKey>("hub");

  // 侧栏「AI 生成」快捷入口（sessionStorage pending action，同路由内也生效）
  useEffect(() => {
    try {
      if (sessionStorage.getItem("edumerge_hub_tab") === "ai") {
        sessionStorage.removeItem("edumerge_hub_tab");
        setTab("ai");
      }
    } catch { /* ignore */ }
  }, []);

  useEffect(() => {
    if (!auth.loading && !auth.token) router.replace("/login");
  }, [auth.loading, auth.token, router]);

  if (auth.loading || !auth.token) {
    return (
      <div className="flex h-full items-center justify-center">
        <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
      </div>
    );
  }

  return (
    <AppShell sidebar={<HubSidebarContent />}>
    <div className="flex flex-col h-full">
      <header className="flex items-center justify-between px-4 py-2 border-b border-border/50 bg-background/50 backdrop-blur shrink-0 gap-2">
        <div className="flex items-center gap-3 min-w-0">
          <Button variant="ghost" size="icon" className="h-8 w-8 rounded-lg shrink-0 md:hidden" onClick={() => router.push("/")}>
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <h1 className="font-brand-heading text-lg font-semibold shrink-0">资料广场</h1>
          <nav className="flex items-center gap-1">
            {([["hub", "广场", <Globe key="h" className="h-4 w-4" />],
               ["ai", "AI 生成", <Sparkles key="a" className="h-4 w-4" />],
               ["mine", "我的分享", <FileText key="m" className="h-4 w-4" />]] as [TabKey, string, React.ReactNode][]).map(([k, label, icon]) => (
              <Button key={k} variant={tab === k ? "default" : "ghost"} size="sm" className="rounded-xl gap-1.5" onClick={() => setTab(k)}>
                {icon}<span className="hidden sm:inline">{label}</span>
              </Button>
            ))}
          </nav>
        </div>
      </header>

      <main id="main-content" tabIndex={-1} className="flex-1 min-h-0 flex flex-col outline-none">
        {/* Tab 切换 150ms 淡入，替代整块瞬跳 */}
        <div key={tab} className="flex-1 min-h-0 flex flex-col animate-in fade-in duration-150">
          {tab === "hub" ? <HubTab /> : tab === "ai" ? <AiTab /> : <MySharesTab />}
        </div>
      </main>
    </div>
    </AppShell>
  );
}

// ═══════ 广场 Tab ═══════

function HubTab() {
  const [docs, setDocs] = useState<DocRecord[]>([]);
  const [total, setTotal] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [page, setPage] = useState(1);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [category, setCategory] = useState("");
  const [keyword, setKeyword] = useState("");
  // 搜索防抖 300ms — 输入即搜（原每键直发请求），清空自动恢复
  const [debouncedKeyword, setDebouncedKeyword] = useState("");
  useEffect(() => {
    const t = setTimeout(() => setDebouncedKeyword(keyword), 300);
    return () => clearTimeout(t);
  }, [keyword]);
  const [categories, setCategories] = useState<string[]>([]);
  const [subjects, setSubjects] = useState<SubjectRecord[]>([]);
  const [joinFor, setJoinFor] = useState<number | null>(null); // 展开学科选择的 docId
  const [joining, setJoining] = useState(false);
  const [joinedIds, setJoinedIds] = useState<Set<number>>(new Set()); // 本次会话已加入的资料（操作结果可见）
  const [previewOf, setPreviewOf] = useState<number | null>(null);
  const [preview, setPreview] = useState<HubPreview | null>(null);
  const [previewLoading, setPreviewLoading] = useState(false);

  const PAGE_SIZE = 12;

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const resp = await listHubDocuments(category || undefined, debouncedKeyword || undefined, 1, PAGE_SIZE);
      setDocs(resp.items);
      setTotal(resp.total);
      setHasMore(resp.hasMore);
      setPage(1);
    } catch {
      toast.error("加载广场失败");
    } finally {
      setLoading(false);
    }
  }, [category, debouncedKeyword]);

  useEffect(() => { load(); }, [load]);

  useEffect(() => {
    getHubCategories().then(setCategories).catch(() => {});
  }, []);

  const loadMore = async () => {
    setLoadingMore(true);
    try {
      const resp = await listHubDocuments(category || undefined, keyword || undefined, page + 1, PAGE_SIZE);
      setDocs((prev) => [...prev, ...resp.items]);
      setTotal(resp.total);
      setHasMore(resp.hasMore);
      setPage((p) => p + 1);
    } catch {
      toast.error("加载更多失败");
    } finally {
      setLoadingMore(false);
    }
  };

  const openJoin = async (docId: number) => {
    if (joinedIds.has(docId)) return; // 已加入的资料不再展开选择器
    setJoinFor(joinFor === docId ? null : docId);
    try {
      setSubjects(await listSubjects());
    } catch { toast.error("加载学科失败"); }
  };

  const handleJoin = async (docId: number, subjectId: number) => {
    setJoining(true);
    try {
      await joinHubDocument(docId, subjectId);
      toast.success("已加入学科，可直接生成测验/闪卡");
      // 操作结果可见化：按钮变为「已加入」而非保持可重复点击
      setJoinedIds((prev) => new Set(prev).add(docId));
      setJoinFor(null);
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "加入失败");
    } finally {
      setJoining(false);
    }
  };

  const openPreview = async (docId: number) => {
    setPreviewOf(docId);
    setPreview(null);
    setPreviewLoading(true);
    try {
      setPreview(await previewHubDocument(docId));
    } catch {
      toast.error("预览加载失败");
      setPreviewOf(null);
    } finally {
      setPreviewLoading(false);
    }
  };

  return (
    <div className="flex-1 overflow-y-auto px-4 sm:px-8 py-5">
      <div className="max-w-4xl mx-auto flex flex-col gap-4">
        <div className="flex items-center gap-2">
          <div className="relative flex-1">
            <Search className="absolute left-2.5 top-1/2 -translate-y-1/2 h-3.5 w-3.5 text-muted-foreground/40" />
            <Input
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
              placeholder="搜索资料标题…（输入即搜）"
              className="pl-8 rounded-xl"
            />
          </div>
          <Button variant="outline" size="icon" className="rounded-xl h-9 w-9 shrink-0" onClick={load} title="刷新">
            <RefreshCw className="h-4 w-4" />
          </Button>
        </div>

        {categories.length > 0 && (
          <div className="flex flex-wrap gap-1.5">
            <CategoryChip active={category === ""} label="全部" onClick={() => setCategory("")} />
            {categories.map((c) => (
              <CategoryChip key={c} active={category === c} label={c} onClick={() => setCategory(c)} />
            ))}
          </div>
        )}

        {!loading && total > 0 && (
          <p className="text-xs text-muted-foreground -mt-1">共 {total} 份资料</p>
        )}

        {loading ? (
          <div className="flex items-center justify-center py-16"><Loader2 className="h-6 w-6 animate-spin text-muted-foreground" /></div>
        ) : docs.length === 0 ? (
          <div className="flex flex-col items-center justify-center py-20 text-center gap-3">
            <Globe className="h-10 w-10 text-muted-foreground/50" />
            <p className="text-sm text-muted-foreground max-w-sm">
              广场还没有资料。可以去「AI 生成」用主题一键生成学习讲义，或把自己的文档分享出来（审核通过后上架）。
            </p>
          </div>
        ) : (
          <div className="flex flex-col gap-2">
            {docs.map((d) => (
              <div key={d.id} className="rounded-xl bg-card border border-border/50 shadow-sm px-4 py-3 flex flex-col gap-2">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2 flex-wrap">
                      <button
                        type="button"
                        onClick={() => openPreview(d.id)}
                        className="text-sm font-medium truncate hover:text-primary transition-colors text-left"
                        title="查看资料预览"
                      >
                        {d.fileName.replace(/\.[^.]+$/, "")}
                      </button>
                      {d.category && <Badge cls="bg-primary/10 text-primary">{d.category}</Badge>}
                      {d.yearLabel && <Badge cls="bg-amber-100 text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">{d.yearLabel}</Badge>}
                      {d.sourceType && SOURCE_BADGE[d.sourceType] && (
                        <Badge cls={SOURCE_BADGE[d.sourceType].cls}>{SOURCE_BADGE[d.sourceType].label}</Badge>
                      )}
                    </div>
                    <div className="text-xs text-muted-foreground mt-1">
                      {d.ownerName ? `来自 ${d.ownerName} · ` : ""}{d.chunkCount ?? 0} 个知识块
                    </div>
                  </div>
                  <div className="flex items-center gap-1.5 shrink-0">
                    <Button size="sm" variant="outline" className="rounded-xl gap-1.5" onClick={() => openPreview(d.id)}>
                      <Eye className="h-3.5 w-3.5" /> 预览
                    </Button>
                    {joinedIds.has(d.id) ? (
                      <Button size="sm" variant="outline" className="rounded-xl gap-1.5 text-emerald-600 dark:text-emerald-400 border-emerald-200 dark:border-emerald-800 hover:bg-emerald-50 dark:hover:bg-emerald-950/30" disabled>
                        <CheckCircle2 className="h-3.5 w-3.5" /> 已加入
                      </Button>
                    ) : (
                      <Button size="sm" className="rounded-xl gap-1.5" onClick={() => openJoin(d.id)}>
                        <Plus className="h-3.5 w-3.5" /> 加入学习
                      </Button>
                    )}
                  </div>
                </div>
                {joinFor === d.id && (
                  <div className="rounded-lg bg-muted/40 border border-border/50 p-2 flex flex-col gap-1">
                    <span className="text-xs text-muted-foreground px-1">选择要加入的学科空间：</span>
                    {subjects.length === 0 ? (
                      <span className="text-xs text-muted-foreground px-1 py-1">暂无学科空间，请先创建。</span>
                    ) : (
                      subjects.map((s) => (
                        <button
                          key={s.id}
                          disabled={joining}
                          onClick={() => handleJoin(d.id, s.id)}
                          className="flex items-center gap-2 rounded-lg px-2 py-1.5 text-sm hover:bg-muted/60 transition-colors text-left disabled:opacity-50"
                        >
                          <span className="h-4 w-4 rounded shrink-0" style={{ backgroundColor: s.color || "#c2410c" }} />
                          {s.name}
                          {s.isDefault && <span className="text-xs text-muted-foreground">（默认）</span>}
                        </button>
                      ))
                    )}
                  </div>
                )}
              </div>
            ))}

            {hasMore && (
              <Button variant="outline" className="rounded-xl self-center" onClick={loadMore} disabled={loadingMore}>
                {loadingMore ? <><Loader2 className="h-4 w-4 animate-spin mr-1.5" />加载中…</> : "加载更多"}
              </Button>
            )}
          </div>
        )}
      </div>

      <HubPreviewPanel
        open={previewOf != null}
        loading={previewLoading}
        preview={preview}
        onClose={() => { setPreviewOf(null); setPreview(null); }}
        onJoin={() => { const id = previewOf; setPreviewOf(null); if (id != null) openJoin(id); }}
      />
    </div>
  );
}

/** 资料预览弹层：元信息 + 大纲目录 + 快速加入 */
function HubPreviewPanel({
  open, loading, preview, onClose, onJoin,
}: {
  open: boolean;
  loading: boolean;
  preview: HubPreview | null;
  onClose: () => void;
  onJoin: () => void;
}) {
  return (
    <Overlay
      open={open}
      onClose={onClose}
      label="资料预览"
      contentClassName="w-[min(94vw,620px)] max-h-[80vh] rounded-2xl bg-card border border-border shadow-lg flex flex-col overflow-hidden"
    >
        <div className="flex items-center justify-between px-5 py-3 border-b border-border/50 shrink-0">
          <p className="text-sm font-medium truncate">{preview?.title ?? "资料预览"}</p>
          <Button variant="ghost" size="icon" className="h-7 w-7" onClick={onClose}>
            <X className="h-4 w-4" />
          </Button>
        </div>

        {loading ? (
          <div className="flex items-center justify-center py-16"><Loader2 className="h-5 w-5 animate-spin text-muted-foreground" /></div>
        ) : !preview ? (
          <p className="text-xs text-muted-foreground text-center py-10">加载失败</p>
        ) : (
          <>
            <div className="flex-1 overflow-y-auto px-5 py-4 flex flex-col gap-3">
              <div className="flex flex-wrap items-center gap-1.5">
                {preview.category && <Badge cls="bg-primary/10 text-primary">{preview.category}</Badge>}
                {preview.yearLabel && <Badge cls="bg-amber-100 text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">{preview.yearLabel}</Badge>}
                {preview.sourceType && SOURCE_BADGE[preview.sourceType] && (
                  <Badge cls={SOURCE_BADGE[preview.sourceType].cls}>{SOURCE_BADGE[preview.sourceType].label}</Badge>
                )}
                <span className="text-xs text-muted-foreground">
                  {preview.chunkCount ?? 0} 个知识块
                  {preview.ownerName ? ` · 来自 ${preview.ownerName}` : ""}
                </span>
              </div>

              {preview.description && (
                <p className="text-xs text-muted-foreground leading-relaxed whitespace-pre-wrap">{preview.description}</p>
              )}

              {preview.sections && preview.sections.length > 0 ? (
                <div>
                  <p className="text-xs font-medium text-foreground/70 mb-2 flex items-center gap-1.5">
                    <ListTree className="h-3.5 w-3.5" /> 内容目录（{preview.sections.length} 章）
                  </p>
                  <div className="flex flex-col gap-1.5">
                    {preview.sections.map((s, i) => (
                      <div key={`${s.title}-${i}`} className="rounded-lg bg-muted/30 px-3 py-2">
                        <p className="text-xs font-medium text-foreground/80">{i + 1}. {s.title}</p>
                        {s.summary && <p className="text-[11px] text-muted-foreground mt-0.5 leading-relaxed">{s.summary}</p>}
                      </div>
                    ))}
                  </div>
                </div>
              ) : (
                <p className="text-xs text-muted-foreground">该资料暂无章节大纲。</p>
              )}
            </div>

            <div className="flex justify-end gap-2 px-5 py-3 border-t border-border/50 shrink-0">
              <Button variant="ghost" size="sm" onClick={onClose}>关闭</Button>
              <Button size="sm" className="rounded-xl gap-1.5" onClick={onJoin}>
                <Plus className="h-3.5 w-3.5" /> 加入我的学科
              </Button>
            </div>
          </>
        )}
    </Overlay>
  );
}

function CategoryChip({ active, label, onClick }: { active: boolean; label: string; onClick: () => void }) {
  return (
    <button
      onClick={onClick}
      className={`px-3 py-1 rounded-full text-xs transition-colors ${
        active ? "bg-primary text-primary-foreground" : "bg-muted/50 text-muted-foreground hover:bg-muted"
      }`}
    >
      {label}
    </button>
  );
}

function Badge({ cls, children }: { cls: string; children: React.ReactNode }) {
  return <span className={`px-1.5 py-0.5 rounded text-[11px] font-medium shrink-0 ${cls}`}>{children}</span>;
}

// ═══════ AI 生成 Tab ═══════

function AiTab() {
  const [topic, setTopic] = useState("");
  const [phase, setPhase] = useState<"input" | "outline" | "generating">("input");
  const [outline, setOutline] = useState<AiOutline | null>(null);
  const [busy, setBusy] = useState(false);
  const [statusText, setStatusText] = useState("");
  const [quota, setQuota] = useState<{ used: number; limit: number; remaining: number } | null>(null);
  const [generatingDocId, setGeneratingDocId] = useState<number | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const pollRef = useRef<ReturnType<typeof setInterval> | null>(null);

  useEffect(() => () => { if (pollRef.current) clearInterval(pollRef.current); }, []);

  const refreshQuota = useCallback(() => {
    getAiQuota().then(setQuota).catch(() => {});
  }, []);

  useEffect(() => { refreshQuota(); }, [refreshQuota]);

  const handleOutline = async () => {
    if (!topic.trim() || busy) return;
    setBusy(true);
    try {
      setOutline(await generateAiOutline(topic.trim()));
      setPhase("outline");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "大纲生成失败");
    } finally {
      setBusy(false);
    }
  };

  /** 大纲不满意 → 重新生成（保留当前主题） */
  const handleRegenerateOutline = async () => {
    if (!topic.trim() || busy) return;
    setBusy(true);
    try {
      setOutline(await generateAiOutline(topic.trim()));
      toast.success("已重新生成大纲");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "大纲生成失败");
    } finally {
      setBusy(false);
    }
  };

  const pollStatus = (docId: number) => {
    const start = Date.now();
    pollRef.current = setInterval(async () => {
      try {
        const doc = await getAiGenerateStatus(docId);
        if (doc.status === "COMPLETED") {
          stopPoll();
          setStatusText("✅ 生成完成！资料已进入「我的文档」，可在学科空间中添加使用。");
          setPhase("input");
          setOutline(null);
          setTopic("");
        } else if (doc.status === "FAILED") {
          stopPoll();
          setStatusText(doc.statusMessage || "生成失败，请重试");
          setPhase("outline");
        } else if (Date.now() - start > 5 * 60_000) {
          stopPoll();
          setStatusText("等待超时，请稍后在「我的分享」或文档列表中查看状态");
          setPhase("outline");
        } else {
          setStatusText(doc.statusMessage || `处理中（${doc.status}）…`);
        }
      } catch { /* 轮询失败静默重试 */ }
    }, 3000);
  };
  const stopPoll = () => { if (pollRef.current) { clearInterval(pollRef.current); pollRef.current = null; } };

  const handleConfirm = async () => {
    if (!outline || busy) return;
    setBusy(true);
    try {
      const task = await confirmAiGeneration(topic.trim(), outline);
      setPhase("generating");
      setGeneratingDocId(task.docId);
      setStatusText("AI 正在撰写各章节内容…");
      pollStatus(task.docId);
      refreshQuota();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "启动生成失败");
      refreshQuota();
    } finally {
      setBusy(false);
    }
  };

  /** 取消生成：删除占位文档，后台任务落盘前会中止 */
  const handleCancelGeneration = async () => {
    if (generatingDocId == null || cancelling) return;
    setCancelling(true);
    try {
      await cancelAiGeneration(generatingDocId);
      stopPoll();
      setGeneratingDocId(null);
      setPhase("outline");
      setStatusText("已取消本次生成。");
      refreshQuota();
      toast.success("已取消生成");
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "取消失败");
    } finally {
      setCancelling(false);
    }
  };

  const updateSection = (idx: number, field: "title" | "summary", value: string) => {
    if (!outline) return;
    const sections = outline.sections.map((s, i) => (i === idx ? { ...s, [field]: value } : s));
    setOutline({ ...outline, sections });
  };

  return (
    <div className="flex-1 overflow-y-auto px-4 sm:px-8 py-5">
      <div className="max-w-2xl mx-auto flex flex-col gap-4">
        {phase === "input" && (
          <>
            <div className="flex items-center justify-between gap-2 text-sm text-muted-foreground">
              <span className="flex items-center gap-2">
                <Sparkles className="h-4 w-4 text-violet-500" />
                输入想学的主题，AI 生成结构化学习讲义，与上传文档同样支持出题、闪卡、对话。
              </span>
              {quota && (
                <span className={`text-xs shrink-0 tabular-nums ${quota.remaining === 0 ? "text-destructive" : ""}`}>
                  今日剩余 {quota.remaining}/{quota.limit} 次
                </span>
              )}
            </div>
            <div className="flex gap-2">
              <Input
                autoFocus
                value={topic}
                onChange={(e) => setTopic(e.target.value)}
                onKeyDown={(e) => e.key === "Enter" && handleOutline()}
                placeholder="如：操作系统 CPU 调度算法 / 高数定积分"
                className="rounded-xl"
              />
              <Button className="rounded-xl gap-1.5 shrink-0" onClick={handleOutline} disabled={busy || !topic.trim() || quota?.remaining === 0}>
                {busy ? <Loader2 className="h-4 w-4 animate-spin" /> : <Sparkles className="h-4 w-4" />}
                生成大纲
              </Button>
            </div>
            {quota?.remaining === 0 && (
              <p className="text-xs text-destructive">今日 AI 生成次数已用完，明天自动重置。</p>
            )}
          </>
        )}

        {phase === "outline" && outline && (
          <>
            <div className="flex items-center justify-between gap-2">
              <Input
                value={outline.title}
                onChange={(e) => setOutline({ ...outline, title: e.target.value })}
                className="font-medium rounded-xl"
                placeholder="资料标题"
              />
              <Button
                variant="outline" size="sm" className="rounded-xl gap-1.5 shrink-0"
                onClick={handleRegenerateOutline} disabled={busy}
                title="对主题重新生成一版大纲"
              >
                {busy ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <RefreshCw className="h-3.5 w-3.5" />}
                重新生成大纲
              </Button>
              <Button variant="ghost" size="icon" className="h-9 w-9 shrink-0" onClick={() => { setPhase("input"); setOutline(null); }}>
                <X className="h-4 w-4" />
              </Button>
            </div>
            <Textarea
              value={outline.description}
              onChange={(e) => setOutline({ ...outline, description: e.target.value })}
              className="rounded-xl min-h-[44px] text-sm"
              placeholder="资料简介"
              rows={2}
            />
            <div className="flex flex-col gap-2">
              {outline.sections.map((s, i) => (
                <div key={i} className="rounded-xl bg-card border border-border/50 p-3 flex flex-col gap-2">
                  <div className="flex items-center gap-2">
                    <span className="text-xs text-muted-foreground w-5 text-center shrink-0">{i + 1}</span>
                    <Input value={s.title} onChange={(e) => updateSection(i, "title", e.target.value)} className="h-8 text-sm rounded-lg" />
                    <Button
                      variant="ghost" size="icon" className="h-7 w-7 shrink-0 text-destructive hover:text-destructive"
                      onClick={() => setOutline({ ...outline, sections: outline.sections.filter((_, j) => j !== i) })}
                    >
                      <X className="h-3.5 w-3.5" />
                    </Button>
                  </div>
                  <Textarea
                    value={s.summary}
                    onChange={(e) => updateSection(i, "summary", e.target.value)}
                    className="rounded-lg min-h-[36px] text-xs"
                    placeholder="本章概要（可编辑）"
                    rows={1}
                  />
                </div>
              ))}
              <Button
                variant="outline" size="sm" className="rounded-xl gap-1.5 self-start"
                onClick={() => setOutline({ ...outline, sections: [...outline.sections, { title: "新章节", summary: "" }] })}
              >
                <Plus className="h-3.5 w-3.5" /> 添加章节
              </Button>
            </div>
            <Button className="rounded-xl gap-1.5 self-end" onClick={handleConfirm} disabled={busy}>
              {busy ? <Loader2 className="h-4 w-4 animate-spin" /> : <Send className="h-4 w-4" />}
              确认并生成全文
            </Button>
          </>
        )}

        {phase === "generating" && (
          <div className="flex flex-col items-center justify-center py-20 gap-3">
            <Loader2 className="h-8 w-8 animate-spin text-primary" />
            <p className="text-sm text-muted-foreground">{statusText || "AI 正在撰写各章节内容…"}</p>
            <p className="text-xs text-muted-foreground/70">生成约需 1-2 分钟，可离开本页，完成后资料自动可用</p>
            <Button
              variant="outline" size="sm" className="rounded-xl gap-1.5 mt-1 border-destructive/30 text-destructive hover:bg-destructive/10"
              onClick={handleCancelGeneration} disabled={cancelling}
            >
              {cancelling ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Ban className="h-3.5 w-3.5" />}
              取消生成
            </Button>
          </div>
        )}

        {phase === "input" && statusText && (
          <div className="rounded-xl bg-muted/40 px-4 py-3 text-sm text-foreground/80">{statusText}</div>
        )}
      </div>
    </div>
  );
}

// ═══════ 我的分享 Tab ═══════

function MySharesTab() {
  const [docs, setDocs] = useState<DocRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [showShareForm, setShowShareForm] = useState(false);
  const [shareDocId, setShareDocId] = useState<number | null>(null);
  const [category, setCategory] = useState("");
  const [yearLabel, setYearLabel] = useState("");
  const [categories, setCategories] = useState<string[]>([]);
  const [revoking, setRevoking] = useState<number | null>(null);
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setDocs(await listMyShares());
    } catch {
      toast.error("加载失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => { load(); }, [load]);
  useEffect(() => { getHubCategories().then(setCategories).catch(() => {}); }, []);

  const handleShare = async () => {
    if (shareDocId == null) return;
    try {
      await shareToHub(shareDocId, category || undefined, yearLabel || undefined);
      toast.success("已提交审核");
      setShowShareForm(false);
      load();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "分享失败");
    }
  };

  /** 撤回分享（待审核/已上架/未通过 → 恢复私有，可改分类后重新分享） */
  const handleUnpublish = async (docId: number) => {
    const ok = await confirm({
      title: "撤回这份分享？",
      description: "撤回后资料将从广场下架，恢复为私有文档，可随时重新分享。",
      confirmLabel: "撤回",
    });
    if (!ok) return;
    setRevoking(docId);
    try {
      await unpublishHubDocument(docId);
      toast.success("已撤回分享");
      load();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "撤回失败");
    } finally {
      setRevoking(null);
    }
  };

  return (
    <div className="flex-1 overflow-y-auto px-4 sm:px-8 py-5">
      <div className="max-w-4xl mx-auto flex flex-col gap-3">
        <div className="flex items-center justify-between">
          <p className="text-xs text-muted-foreground">把你的文档分享到广场供他人学习，审核通过后上架。</p>
          {showShareForm && (
            <Button variant="ghost" size="icon" className="h-8 w-8" onClick={() => setShowShareForm(false)}>
              <X className="h-4 w-4" />
            </Button>
          )}
        </div>

        {showShareForm && (
          <div className="rounded-xl bg-card border border-border/50 p-4 flex flex-col gap-2.5">
            <span className="text-sm font-medium">选择要分享的文档（需已处理完成）</span>
            <ShareDocPicker shareDocId={shareDocId} setShareDocId={setShareDocId} />
            <div className="flex flex-col gap-1.5">
              <span className="text-xs text-muted-foreground">分类（预定义，便于他人筛选）</span>
              <div className="flex flex-wrap gap-1.5">
                {categories.map((c) => (
                  <CategoryChip key={c} active={category === c} label={c} onClick={() => setCategory(category === c ? "" : c)} />
                ))}
              </div>
            </div>
            <div className="flex gap-2">
              <Input value={yearLabel} onChange={(e) => setYearLabel(e.target.value)} placeholder="年份（可选，如 2026）" className="rounded-xl h-9 text-sm w-44" />
            </div>
            <Button size="sm" className="rounded-xl gap-1.5 self-end" disabled={shareDocId == null} onClick={handleShare}>
              <Send className="h-3.5 w-3.5" /> 提交审核
            </Button>
          </div>
        )}

        {!showShareForm && (
          <Button variant="outline" size="sm" className="rounded-xl gap-1.5 self-start" onClick={() => setShowShareForm(true)}>
            <GraduationCap className="h-4 w-4" /> 分享新文档
          </Button>
        )}

        {loading ? (
          <div className="flex items-center justify-center py-12"><Loader2 className="h-5 w-5 animate-spin text-muted-foreground" /></div>
        ) : docs.length === 0 ? (
          <p className="text-xs text-muted-foreground py-6 text-center">还没有分享过文档。</p>
        ) : (
          <div className="flex flex-col gap-2">
            {docs.map((d) => {
              const badge = VISIBILITY_BADGE[d.visibility ?? "PRIVATE"];
              return (
                <div key={d.id} className="rounded-xl bg-card border border-border/50 shadow-sm px-4 py-3 flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-sm truncate">{d.fileName.replace(/\.[^.]+$/, "")}</div>
                    {d.category && <div className="text-xs text-muted-foreground mt-0.5">分类：{d.category}</div>}
                    {d.statusMessage && d.visibility === "REJECTED" && (
                      <div className="text-xs text-destructive mt-0.5">{d.statusMessage}</div>
                    )}
                  </div>
                  <div className="flex items-center gap-2 shrink-0">
                    {badge && <Badge cls={badge.cls}><span className="inline-flex items-center gap-1">{badge.icon}{badge.label}</span></Badge>}
                    {d.visibility !== "PRIVATE" && (
                      <Button
                        variant="ghost" size="sm"
                        className="rounded-xl gap-1.5 text-muted-foreground hover:text-destructive"
                        onClick={() => handleUnpublish(d.id)}
                        disabled={revoking === d.id}
                        title="撤回分享，恢复为私有文档"
                      >
                        {revoking === d.id ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Undo2 className="h-3.5 w-3.5" />}
                        撤回
                      </Button>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
      {confirmDialog}
    </div>
  );
}

function ShareDocPicker({ shareDocId, setShareDocId }: {
  shareDocId: number | null;
  setShareDocId: (id: number) => void;
}) {
  const [docs, setDocs] = useState<DocRecord[]>([]);
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);

  // 点击外部收起浮层（原仅按钮再点或选中才关，浮层会滞留）
  useEffect(() => {
    if (!open) return;
    const onDocClick = (e: MouseEvent) => {
      if (wrapRef.current && !wrapRef.current.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener("mousedown", onDocClick);
    return () => document.removeEventListener("mousedown", onDocClick);
  }, [open]);

  useEffect(() => {
    (async () => {
      try {
        const { listDocuments } = await import("@/lib/api");
        const all = await listDocuments();
        setDocs(all.filter((d) => !d.visibility || d.visibility === "PRIVATE" || d.visibility === "REJECTED"));
      } catch { toast.error("加载文档失败"); }
    })();
  }, []);

  const picked = docs.find((d) => d.id === shareDocId);
  return (
    <div className="relative" ref={wrapRef}>
      <button
        onClick={() => setOpen(!open)}
        className="w-full flex items-center justify-between rounded-xl border border-border/50 bg-muted/30 px-3 py-2 text-sm text-left"
      >
        <span className={picked ? "" : "text-muted-foreground"}>{picked ? picked.fileName.replace(/\.[^.]+$/, "") : "选择文档…"}</span>
        <ChevronDown className="h-4 w-4 text-muted-foreground" />
      </button>
      {open && (
        <div className="absolute z-10 mt-1 w-full max-h-56 overflow-y-auto rounded-xl border border-border/50 bg-card shadow-md">
          {docs.length === 0 ? (
            <p className="text-xs text-muted-foreground px-3 py-2">没有可分享的文档</p>
          ) : docs.map((d) => (
            <button
              key={d.id}
              onClick={() => { setShareDocId(d.id); setOpen(false); }}
              className="w-full text-left px-3 py-2 text-sm hover:bg-muted/60 transition-colors"
            >
              {d.fileName.replace(/\.[^.]+$/, "")}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
