"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import dynamic from "next/dynamic";
import { useParams, useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth-context";
import {
  listSubjects, listSubjectDocuments, addSubjectDocuments, removeSubjectDocument,
  reorderSubjectDocuments, listDocuments, listErrorBookBySubject, listWeaknessBySubject,
  saveQuizAttempt, updateSubject, getDocumentOutline,
  type SubjectRecord, type DocRecord, type ErrorBookItem, type WeaknessItem,
} from "@/lib/api";
import { isAnsweredCorrect } from "@/lib/answerJudge";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Overlay } from "@/components/ui/overlay";
import { AppShell } from "@/components/shell/AppShell";
import { SubjectSidebarContent } from "@/components/shell/view-panels";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { toast } from "sonner";
import {
  ArrowLeft, Loader2, FileText, Plus, X, ArrowUp, ArrowDown,
  Layers, ListChecks, MessagesSquare, BarChart3, BookOpen,
  CalendarDays, Pencil, ChevronRight, CircleCheck, Circle,
  GitFork, NotebookPen, Timer, Network,
} from "lucide-react";

import { SUBJECT_COLORS } from "@/lib/categoryColors";

function LazyTabFallback() {
  return (
    <div className="flex flex-1 items-center justify-center py-20">
      <Loader2 className="h-6 w-6 animate-spin text-muted-foreground/50" />
    </div>
  );
}

// 学科 Tab 按需加载：未访问的 Tab 不下载对应 chunk
const QuizView = dynamic(() => import("@/components/QuizView").then((m) => m.QuizView), { ssr: false, loading: LazyTabFallback });
const FlashcardView = dynamic(() => import("@/components/FlashcardView").then((m) => m.FlashcardView), { ssr: false, loading: LazyTabFallback });
const MindMapView = dynamic(() => import("@/components/MindMapView").then((m) => m.MindMapView), { ssr: false, loading: LazyTabFallback });
const KnowledgeGraphPage = dynamic(() => import("@/components/KnowledgeGraphPage").then((m) => m.KnowledgeGraphPage), { ssr: false, loading: LazyTabFallback });
const StudyNoteView = dynamic(() => import("@/components/StudyNoteView").then((m) => m.StudyNoteView), { ssr: false, loading: LazyTabFallback });
const ExamSimulatorView = dynamic(() => import("@/components/ExamSimulatorView").then((m) => m.ExamSimulatorView), { ssr: false, loading: LazyTabFallback });
const ChatRoom = dynamic(() => import("@/components/chat/ChatRoom").then((m) => m.ChatRoom), { ssr: false, loading: LazyTabFallback });

type TabKey = "docs" | "quiz" | "flashcard" | "mindmap" | "concept" | "note" | "exam" | "chat" | "stats";

const TABS: { key: TabKey; label: string; icon: React.ReactNode }[] = [
  { key: "docs", label: "文档", icon: <FileText className="h-4 w-4" /> },
  { key: "quiz", label: "测验", icon: <ListChecks className="h-4 w-4" /> },
  { key: "flashcard", label: "闪卡", icon: <Layers className="h-4 w-4" /> },
  { key: "mindmap", label: "图谱", icon: <GitFork className="h-4 w-4" /> },
  { key: "concept", label: "概念", icon: <Network className="h-4 w-4" /> },
  { key: "note", label: "笔记", icon: <NotebookPen className="h-4 w-4" /> },
  { key: "exam", label: "模考", icon: <Timer className="h-4 w-4" /> },
  { key: "chat", label: "对话", icon: <MessagesSquare className="h-4 w-4" /> },
  { key: "stats", label: "统计", icon: <BarChart3 className="h-4 w-4" /> },
];

export default function SubjectDetailPage() {
  const auth = useAuth();
  const router = useRouter();
  const params = useParams();
  const subjectId = Number(params.subjectId);

  const [subject, setSubject] = useState<SubjectRecord | null>(null);
  const [docs, setDocs] = useState<DocRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [tab, setTab] = useState<TabKey>("docs");
  // Tab 保活（仅 quiz/flashcard/chat）：首次访问才挂载，切走时 CSS 隐藏不卸载 — 状态/滚动不丢
  const [tabVisited, setTabVisited] = useState<Set<TabKey>>(() => new Set(["docs"]));
  useEffect(() => {
    setTabVisited((prev) => (prev.has(tab) ? prev : new Set(prev).add(tab)));
  }, [tab]);
  const [showAddPanel, setShowAddPanel] = useState(false);
  const [allDocs, setAllDocs] = useState<DocRecord[]>([]);
  const [editingSubject, setEditingSubject] = useState(false);
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  useEffect(() => {
    if (!auth.loading && !auth.token) router.replace("/login");
  }, [auth.loading, auth.token, router]);

  const reload = useCallback(async () => {
    try {
      const [subjects, docList] = await Promise.all([
        listSubjects(),
        listSubjectDocuments(subjectId),
      ]);
      const found = subjects.find((s) => s.id === subjectId) ?? null;
      setSubject(found);
      setDocs(docList);
    } catch {
      toast.error("加载学科失败");
    } finally {
      setLoading(false);
    }
  }, [subjectId]);

  useEffect(() => {
    if (auth.token && Number.isFinite(subjectId)) reload();
  }, [auth.token, subjectId, reload]);

  const openAddPanel = async () => {
    setShowAddPanel(true);
    try {
      setAllDocs(await listDocuments());
    } catch {
      toast.error("加载文档列表失败");
    }
  };

  const addableDocs = useMemo(() => {
    const inSubject = new Set(docs.map((d) => d.id));
    return allDocs.filter((d) => !inSubject.has(d.id));
  }, [allDocs, docs]);

  const handleAdd = async (docId: number) => {
    try {
      await addSubjectDocuments(subjectId, [docId]);
      toast.success("已加入学科");
      reload();
    } catch {
      toast.error("添加失败");
    }
  };

  const handleRemove = async (docId: number) => {
    const doc = docs.find((d) => d.id === docId);
    const ok = await confirm({
      title: `移出文档「${doc?.fileName ?? ""}」？`,
      description: "仅从本学科移出，文档本体与已生成内容不受影响，可随时重新添加。",
      confirmLabel: "移出",
    });
    if (!ok) return;
    try {
      await removeSubjectDocument(subjectId, docId);
      toast.success("已移出学科");
      reload();
    } catch {
      toast.error("移除失败");
    }
  };

  const handleMove = async (index: number, dir: -1 | 1) => {
    const next = [...docs];
    const target = index + dir;
    if (target < 0 || target >= next.length) return;
    [next[index], next[target]] = [next[target], next[index]];
    setDocs(next); // 乐观更新
    try {
      await reorderSubjectDocuments(subjectId, next.map((d) => d.id));
    } catch {
      toast.error("排序保存失败");
      reload();
    }
  };

  // 进入学习：深链直达主页该文档的学习流（/?doc=&step=，sessionStorage 兜底机制仍在）
  const handleStudy = (docId: number) => {
    router.push(`/?doc=${docId}&step=1`);
  };

  if (auth.loading || !auth.token) {
    return (
      <div className="flex h-full items-center justify-center">
        <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
      </div>
    );
  }

  return (
    <AppShell sidebar={<SubjectSidebarContent activeId={subjectId} />}>
    <div className="flex flex-col h-full">
      <header className="flex items-center justify-between px-4 py-2 border-b border-border/50 bg-background/50 backdrop-blur shrink-0">
        <div className="flex items-center gap-3 min-w-0">
          <Button variant="ghost" size="icon" className="h-8 w-8 rounded-lg shrink-0 md:hidden" onClick={() => router.push("/subjects")}>
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <span
            className="h-7 w-7 rounded-lg flex items-center justify-center shrink-0 text-white"
            style={{ backgroundColor: subject?.color || "#c2410c" }}
          >
            <BookOpen className="h-3.5 w-3.5" />
          </span>
          <h1 className="font-brand-heading text-lg font-semibold truncate">
            {subject?.name ?? "学科空间"}
          </h1>
          <span className="hidden sm:inline text-xs text-muted-foreground shrink-0">{docs.length} 份文档</span>
          {subject?.targetExamDate && (
            <span className="hidden sm:inline-flex items-center gap-1 text-xs px-2 py-0.5 rounded-lg bg-amber-100 text-amber-700 dark:bg-amber-950/40 dark:text-amber-300 shrink-0">
              <CalendarDays className="h-3 w-3" />
              目标 {subject.targetExamDate}
            </span>
          )}
          <Button
            variant="ghost"
            size="icon"
            className="h-7 w-7 shrink-0 text-muted-foreground hover:text-foreground"
            title="编辑学科信息"
            onClick={() => setEditingSubject(true)}
          >
            <Pencil className="h-3.5 w-3.5" />
          </Button>
        </div>
        <nav className="flex min-w-0 items-center gap-1 overflow-x-auto px-1">
          {TABS.map((t) => (
            <Button
              key={t.key}
              variant={tab === t.key ? "default" : "ghost"}
              size="sm"
              className="shrink-0 rounded-xl gap-1.5 max-md:h-11"
              onClick={(e) => {
                setTab(t.key);
                // 移动横滚容器内把激活 Tab 滚入视野（审计 F2-018）
                e.currentTarget.scrollIntoView({ behavior: "smooth", inline: "nearest", block: "nearest" });
              }}
            >
              {t.icon}
              <span className="hidden sm:inline">{t.label}</span>
            </Button>
          ))}
        </nav>
      </header>

      <main id="main-content" tabIndex={-1} className="flex-1 min-h-0 flex flex-col outline-none">
        {loading ? (
          <div className="flex items-center justify-center py-20">
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
          </div>
        ) : (
          <>
            {/* 保活容器（仅 quiz/flashcard/chat）：切走时 CSS 隐藏不卸载 — 答题/对话上下文不丢 */}
            {tabVisited.has("quiz") && (
              <div className={cn("flex-1 min-h-0", tab === "quiz" ? "block" : "hidden")}>
                <QuizView
                  docId={null}
                  docUuid={null}
                  sessionId={null}
                  subjectId={subjectId}
                  docNameMap={Object.fromEntries(docs.map((d) => [d.id, d.fileName.replace(/\.[^.]+$/, "")]))}
                />
              </div>
            )}
            {tabVisited.has("flashcard") && (
              <div className={cn("flex-1 min-h-0", tab === "flashcard" ? "block" : "hidden")}>
                <FlashcardView
                  docId={null}
                  docUuid={null}
                  sessionId={null}
                  subjectId={subjectId}
                  docNameMap={Object.fromEntries(docs.map((d) => [d.id, d.fileName.replace(/\.[^.]+$/, "")]))}
                />
              </div>
            )}
            {tabVisited.has("chat") && (
              <div className={cn("flex-1 min-h-0", tab === "chat" ? "block" : "hidden")}>
                <ChatRoom docUuid={null} docId={null} subjectId={subjectId} activityType="SUBJECT_CHAT" contextHint={null} />
              </div>
            )}
            {tab === "docs" && (
              <DocsTab
                subjectId={subjectId}
                docs={docs}
                showAddPanel={showAddPanel}
                addableDocs={addableDocs}
                onOpenAddPanel={openAddPanel}
                onCloseAddPanel={() => setShowAddPanel(false)}
                onAdd={handleAdd}
                onRemove={handleRemove}
                onMove={handleMove}
                onStudy={handleStudy}
              />
            )}
            {tab === "mindmap" && (
              <div className="flex-1 min-h-0">
                <MindMapView docId={null} subjectId={subjectId} docStatus="COMPLETED" />
              </div>
            )}
            {tab === "concept" && (
              <div className="flex-1 min-h-0">
                <KnowledgeGraphPage
                  sessions={docs.map((d) => ({ id: d.id, fileName: d.fileName, title: d.fileName, docId: d.id }))}
                  onSelectSession={() => { /* 学科模式统一走 onSelectDocument */ }}
                  onSelectDocument={handleStudy}
                  onOpenChat={() => setTab("chat")}
                  subjectId={subjectId}
                />
              </div>
            )}
            {tab === "note" && (
              <div className="flex-1 min-h-0">
                <StudyNoteView docId={null} subjectId={subjectId} docStatus="COMPLETED" />
              </div>
            )}
            {tab === "exam" && (
              <div className="flex-1 min-h-0">
                <ExamSimulatorView
                  docId={null}
                  docUuid={null}
                  sessionId={null}
                  subjectDocIds={docs.map((d) => d.id)}
                  onClose={() => setTab("docs")}
                />
              </div>
            )}
            {tab === "stats" && <StatsTab subjectId={subjectId} />}
          </>
        )}
      </main>

      {subject && (
        <SubjectEditPanel
          open={editingSubject}
          subject={subject}
          onClose={() => setEditingSubject(false)}
          onSaved={(s) => { setSubject(s); setEditingSubject(false); }}
        />
      )}
      {confirmDialog}
    </div>
    </AppShell>
  );
}

// ═══════ 学科信息编辑面板 ═══════

function SubjectEditPanel({
  open, subject, onClose, onSaved,
}: {
  open: boolean;
  subject: SubjectRecord;
  onClose: () => void;
  onSaved: (s: SubjectRecord) => void;
}) {
  const [name, setName] = useState(subject.name);
  const [description, setDescription] = useState(subject.description ?? "");
  const [color, setColor] = useState(subject.color || "#c2410c");
  const [targetExamDate, setTargetExamDate] = useState(subject.targetExamDate ?? "");
  const [saving, setSaving] = useState(false);

  // 常挂载（支持出场动画）→ 每次打开时从 subject 重置表单，避免残留上次输入
  useEffect(() => {
    if (!open) return;
    setName(subject.name);
    setDescription(subject.description ?? "");
    setColor(subject.color || "#c2410c");
    setTargetExamDate(subject.targetExamDate ?? "");
    setSaving(false);
  }, [open, subject]);

  const handleSave = async () => {
    if (!name.trim()) { toast.error("学科名称不能为空"); return; }
    setSaving(true);
    try {
      const updated = await updateSubject(subject.id, {
        name: name.trim(),
        description,
        color,
        targetExamDate,
      });
      toast.success("学科信息已更新");
      onSaved(updated);
    } catch {
      toast.error("保存失败");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Overlay
      open={open}
      onClose={onClose}
      label="编辑学科信息"
      contentClassName="rounded-2xl bg-card border border-border shadow-lg p-5 flex flex-col gap-4"
    >
        <div className="flex items-center justify-between">
          <p className="text-sm font-medium">编辑学科信息</p>
          <Button variant="ghost" size="icon" className="h-7 w-7" onClick={onClose}>
            <X className="h-4 w-4" />
          </Button>
        </div>

        <div className="flex flex-col gap-1.5">
          <label className="text-xs text-muted-foreground">学科名称</label>
          <Input value={name} onChange={(e) => setName(e.target.value)} placeholder="如：408 计算机学科基础" />
        </div>

        <div className="flex flex-col gap-1.5">
          <label className="text-xs text-muted-foreground">简介</label>
          <textarea
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            rows={3}
            placeholder="一句话描述这门学科的学习目标"
            className="w-full rounded-lg border border-border/50 bg-muted/30 px-3 py-2 text-sm text-foreground placeholder:text-muted-foreground/40 outline-none focus:border-primary/30 transition-all resize-none"
          />
        </div>

        <div className="flex flex-col gap-1.5">
          <label className="text-xs text-muted-foreground">标识色</label>
          <div className="flex items-center gap-2">
            {SUBJECT_COLORS.map((c) => (
              <button
                key={c}
                type="button"
                className="h-6 w-6 rounded-full border-2 transition-transform hover:scale-110"
                style={{ backgroundColor: c, borderColor: color === c ? c : "transparent", outline: color === c ? `2px solid ${c}55` : "none" }}
                onClick={() => setColor(c)}
                aria-label={`颜色 ${c}`}
              />
            ))}
          </div>
        </div>

        <div className="flex flex-col gap-1.5">
          <label className="text-xs text-muted-foreground">目标考试日期（可选）</label>
          <Input type="date" value={targetExamDate} onChange={(e) => setTargetExamDate(e.target.value)} />
        </div>

        <div className="flex justify-end gap-2">
          <Button variant="ghost" size="sm" onClick={onClose}>取消</Button>
          <Button size="sm" onClick={handleSave} disabled={saving}>
            {saving ? "保存中..." : "保存"}
          </Button>
        </div>
    </Overlay>
  );
}

// ═══════ 文档管理 Tab ═══════

function DocsTab(props: {
  subjectId: number;
  docs: DocRecord[];
  showAddPanel: boolean;
  addableDocs: DocRecord[];
  onOpenAddPanel: () => void;
  onCloseAddPanel: () => void;
  onAdd: (docId: number) => void;
  onRemove: (docId: number) => void;
  onMove: (index: number, dir: -1 | 1) => void;
  onStudy: (docId: number) => void;
}) {
  const { subjectId, docs, showAddPanel, addableDocs, onOpenAddPanel, onCloseAddPanel, onAdd, onRemove, onMove, onStudy } = props;
  return (
    <div className="flex-1 overflow-y-auto px-4 sm:px-8 py-6">
      <div className="max-w-3xl mx-auto flex flex-col gap-3">
        <div className="flex items-center justify-between">
          <p className="text-xs text-muted-foreground">文档按学习路径顺序排列，生成测验/闪卡时跨全部文档取材。</p>
          <Button size="sm" variant="outline" className="rounded-xl gap-1.5" onClick={onOpenAddPanel}>
            <Plus className="h-4 w-4" /> 添加文档
          </Button>
        </div>

        {showAddPanel && (
          <div className="rounded-2xl bg-card border border-border/50 shadow-sm p-4 flex flex-col gap-2">
            <div className="flex items-center justify-between">
              <span className="text-sm font-medium">从我的文档中添加</span>
              <Button variant="ghost" size="icon" className="h-7 w-7" onClick={onCloseAddPanel}>
                <X className="h-4 w-4" />
              </Button>
            </div>
            {addableDocs.length === 0 ? (
              <p className="text-xs text-muted-foreground py-3">没有可添加的文档（全部文档已在学科中，或尚未上传）。</p>
            ) : (
              <div className="flex flex-col gap-1 max-h-64 overflow-y-auto">
                {addableDocs.map((d) => (
                  <div key={d.id} className="flex items-center justify-between rounded-lg px-3 py-2 hover:bg-muted/50">
                    <span className="text-sm truncate">{d.fileName}</span>
                    <Button size="sm" variant="ghost" className="h-7 rounded-lg" onClick={() => onAdd(d.id)}>添加</Button>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {docs.length === 0 ? (
          <div className="flex flex-col items-center justify-center py-20 text-center gap-3">
            <FileText className="h-10 w-10 text-muted-foreground/50" />
            <p className="text-sm text-muted-foreground">学科下还没有文档，点击「添加文档」开始学习。</p>
          </div>
        ) : (
          <div className="flex flex-col gap-2">
            {docs.map((d, i) => (
              <DocRow
                key={d.id}
                subjectId={subjectId}
                doc={d}
                index={i}
                total={docs.length}
                onMove={onMove}
                onRemove={onRemove}
                onStudy={onStudy}
              />
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

/** 学科内文档行：点击进入学习 + 展开查看大纲章节 checklist（进度本地持久化） */
function DocRow({
  subjectId, doc, index, total, onMove, onRemove, onStudy,
}: {
  subjectId: number;
  doc: DocRecord;
  index: number;
  total: number;
  onMove: (index: number, dir: -1 | 1) => void;
  onRemove: (docId: number) => void;
  onStudy: (docId: number) => void;
}) {
  const storageKey = `edumerge_subject_checklist_${subjectId}_${doc.id}`;
  const [expanded, setExpanded] = useState(false);
  const [chapters, setChapters] = useState<{ id: string; title: string }[]>([]);
  const [checked, setChecked] = useState<Set<string>>(new Set());
  const [loadingChapters, setLoadingChapters] = useState(false);
  const [chaptersError, setChaptersError] = useState(false);
  const [loadedOnce, setLoadedOnce] = useState(false);

  // 恢复本地勾选进度
  useEffect(() => {
    try {
      const raw = localStorage.getItem(storageKey);
      if (raw) setChecked(new Set(JSON.parse(raw) as string[]));
    } catch { /* ignore */ }
  }, [storageKey]);

  const persist = (next: Set<string>) => {
    setChecked(next);
    try { localStorage.setItem(storageKey, JSON.stringify(Array.from(next))); } catch { /* ignore */ }
  };

  const loadChapters = async () => {
    setLoadingChapters(true);
    setChaptersError(false);
    try {
      const outline = await getDocumentOutline(doc.id);
      const sections = outline?.outline?.sections ?? [];
      const flat: { id: string; title: string }[] = [];
      for (const s of sections) {
        if (s.title) flat.push({ id: s.id ?? s.title, title: s.title });
        for (const c of s.children ?? []) {
          if (c.title) flat.push({ id: c.id ?? c.title, title: `· ${c.title}` });
        }
      }
      setChapters(flat);
    } catch {
      setChaptersError(true); // 加载失败 ≠ 没有大纲，必须可见且可重试
    }
    setLoadingChapters(false);
    setLoadedOnce(true);
  };

  const handleToggleExpand = () => {
    const next = !expanded;
    setExpanded(next);
    if (next && !loadedOnce) loadChapters();
  };

  const toggleChapter = (id: string) => {
    const next = new Set(checked);
    if (next.has(id)) next.delete(id); else next.add(id);
    persist(next);
  };

  const doneCount = chapters.filter((c) => checked.has(c.id)).length;

  return (
    <div className="rounded-xl bg-card border border-border/50 shadow-sm overflow-hidden">
      <div className="group flex items-center gap-2 px-3 py-2.5">
        <button
          type="button"
          onClick={handleToggleExpand}
          className="shrink-0 h-6 w-6 flex items-center justify-center rounded-md text-muted-foreground hover:bg-muted hover:text-foreground transition-all"
          title="展开章节进度"
        >
          <ChevronRight className={cn("h-3.5 w-3.5 transition-transform duration-200", expanded && "rotate-90")} />
        </button>
        <span className="text-xs text-muted-foreground w-5 text-center shrink-0">{index + 1}</span>
        <button
          type="button"
          onClick={() => onStudy(doc.id)}
          className="flex items-center gap-2 flex-1 min-w-0 text-left group/name"
          title="进入学习"
        >
          <FileText className="h-4 w-4 text-muted-foreground shrink-0" />
          <span className="text-sm truncate group-hover/name:text-primary transition-colors">{doc.fileName}</span>
        </button>
        {chapters.length > 0 && (
          <span className={cn(
            "text-[11px] tabular-nums shrink-0",
            doneCount === chapters.length ? "text-emerald-600 dark:text-emerald-400" : "text-muted-foreground",
          )}>
            {doneCount}/{chapters.length}
          </span>
        )}
        <span className="text-xs text-muted-foreground shrink-0">{doc.status === "COMPLETED" ? "已处理" : doc.status}</span>
        <div className="flex items-center gap-0.5 opacity-0 group-hover:opacity-100 max-md:opacity-100 transition-opacity shrink-0">
          <Button variant="ghost" size="icon" className="h-7 w-7" title="进入学习" onClick={() => onStudy(doc.id)}>
            <BookOpen className="h-3.5 w-3.5" />
          </Button>
          <Button variant="ghost" size="icon" className="h-7 w-7" disabled={index === 0} onClick={() => onMove(index, -1)}>
            <ArrowUp className="h-3.5 w-3.5" />
          </Button>
          <Button variant="ghost" size="icon" className="h-7 w-7" disabled={index === total - 1} onClick={() => onMove(index, 1)}>
            <ArrowDown className="h-3.5 w-3.5" />
          </Button>
          <Button variant="ghost" size="icon" className="h-7 w-7 max-md:h-11 max-md:w-11 text-destructive hover:text-destructive" onClick={() => onRemove(doc.id)}>
            <X className="h-3.5 w-3.5" />
          </Button>
        </div>
      </div>

      {expanded && (
        <div className="border-t border-border/50 px-3 py-2.5 bg-muted/20">
          {loadingChapters ? (
            <div className="flex items-center gap-2 text-xs text-muted-foreground py-1">
              <Loader2 className="h-3 w-3 animate-spin" /> 加载章节...
            </div>
          ) : chaptersError ? (
            <div className="flex items-center justify-between text-xs py-1">
              <span className="text-destructive/80">章节大纲加载失败</span>
              <button
                type="button"
                onClick={loadChapters}
                className="rounded px-1.5 py-1 font-medium text-primary hover:bg-primary/10 transition-colors"
              >
                重试
              </button>
            </div>
          ) : chapters.length === 0 ? (
            <p className="text-xs text-muted-foreground py-1">该文档暂无章节大纲（处理完成后自动生成）。</p>
          ) : (
            <div className="flex flex-col gap-0.5 max-h-64 overflow-y-auto">
              {chapters.map((c) => {
                const on = checked.has(c.id);
                return (
                  <button
                    key={c.id}
                    type="button"
                    onClick={() => toggleChapter(c.id)}
                    className="flex items-start gap-2 rounded-lg px-2 py-1.5 text-left hover:bg-muted/60 transition-all"
                  >
                    {on
                      ? <CircleCheck className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-400 shrink-0 mt-0.5" />
                      : <Circle className="h-3.5 w-3.5 text-muted-foreground/40 shrink-0 mt-0.5" />}
                    <span className={cn("text-xs leading-relaxed", on ? "text-muted-foreground line-through" : "text-foreground/80")}>
                      {c.title}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </div>
      )}
    </div>
  );
}

// ═══════ 统计 Tab（学科级错题本 + 薄弱度） ═══════

function StatsTab({ subjectId }: { subjectId: number }) {
  const [errorBook, setErrorBook] = useState<ErrorBookItem[]>([]);
  const [weakness, setWeakness] = useState<WeaknessItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [practicing, setPracticing] = useState(false);
  // 错题条目受控展开（替代原生 details，可主题化+入场动画）
  const [expandedErrors, setExpandedErrors] = useState<Set<number>>(new Set());

  const loadErrorBook = useCallback(() => {
    listErrorBookBySubject(subjectId).then((eb) => setErrorBook(eb)).catch(() => {});
  }, [subjectId]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    Promise.all([
      listErrorBookBySubject(subjectId).catch(() => []),
      listWeaknessBySubject(subjectId).catch(() => []),
    ]).then(([eb, wk]) => {
      if (cancelled) return;
      setErrorBook(eb);
      setWeakness(wk);
      setLoading(false);
    });
    return () => { cancelled = true; };
  }, [subjectId]);

  const startPractice = () => setPracticing(true);

  if (loading) {
    return (
      <div className="flex items-center justify-center py-20">
        <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
      </div>
    );
  }

  return (
    <div className="flex-1 overflow-y-auto px-4 sm:px-8 py-6">
      <div className="max-w-3xl mx-auto flex flex-col gap-6">
        <section>
          <h2 className="text-sm font-medium mb-3">掌握度（按卡组）</h2>
          {weakness.length === 0 ? (
            <p className="text-xs text-muted-foreground">完成一次学科测验后，这里会显示各卡组的正确率。</p>
          ) : (
            <div className="flex flex-col gap-2">
              {weakness.map((w) => (
                <div key={w.deckId} className="flex items-center gap-3 animate-in fade-in duration-300">
                  <span className="text-xs text-muted-foreground w-24 truncate">卡组 #{w.deckId}</span>
                  <div className="flex-1 h-2 rounded-full bg-muted overflow-hidden">
                    <div
                      className={`h-full rounded-full transition-all duration-700 ease-out ${w.accuracyRate >= 80 ? "bg-emerald-500" : w.accuracyRate >= 60 ? "bg-amber-500" : "bg-red-500"}`}
                      style={{ width: `${w.accuracyRate}%` }}
                    />
                  </div>
                  <span className="text-xs w-20 text-right shrink-0">{w.accuracyRate}%（{w.correctCount}/{w.totalQuestions}）</span>
                </div>
              ))}
            </div>
          )}
        </section>

        <section>
          <div className="flex items-center justify-between mb-3">
            <h2 className="text-sm font-medium">学科错题本（{errorBook.length}）</h2>
            {errorBook.length > 0 && !practicing && (
              <Button size="sm" className="rounded-xl gap-1.5" onClick={() => startPractice()}>
                <ListChecks className="h-3.5 w-3.5" /> 回顾练习
              </Button>
            )}
          </div>
          {errorBook.length === 0 ? (
            <p className="text-xs text-muted-foreground">暂无错题。做错的题目会按错误次数聚合在这里。</p>
          ) : practicing ? (
            <ErrorPractice
              items={errorBook}
              onExit={() => { setPracticing(false); loadErrorBook(); }}
            />
          ) : (
            <div className="flex flex-col gap-2">
              {errorBook.map((q) => {
                const open = expandedErrors.has(q.quizId);
                return (
                  <div key={q.quizId} className="rounded-xl bg-card border border-border/50 shadow-sm overflow-hidden">
                    <button
                      type="button"
                      className="w-full px-4 py-3 text-left text-sm cursor-pointer select-none hover:bg-muted/30 transition-colors flex items-center gap-2"
                      onClick={() => setExpandedErrors((prev) => {
                        const next = new Set(prev);
                        if (next.has(q.quizId)) next.delete(q.quizId); else next.add(q.quizId);
                        return next;
                      })}
                      aria-expanded={open}
                    >
                      <ChevronRight className={cn("h-3.5 w-3.5 shrink-0 text-muted-foreground/50 transition-transform duration-200", open && "rotate-90")} />
                      <span className="min-w-0 flex-1">
                        <span className="text-destructive text-xs mr-2">错 {q.errorCount} 次</span>
                        {q.question}
                      </span>
                    </button>
                    {open && (
                      <div className="border-t border-border/50 px-4 py-3 text-xs text-muted-foreground whitespace-pre-wrap animate-in fade-in duration-200">
                        <div className="mb-1"><span className="font-medium text-foreground">正确答案：</span>{q.answer}</div>
                        {q.explanation && <div><span className="font-medium text-foreground">解析：</span>{q.explanation}</div>}
                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </section>
      </div>
    </div>
  );
}

// ═══════ 错题回顾练习（学科级，REVIEW 口径不污染统计） ═══════

function ErrorPractice({ items, onExit }: { items: ErrorBookItem[]; onExit: () => void }) {
  const [idx, setIdx] = useState(0);
  const [selected, setSelected] = useState<string | null>(null);
  const [submitted, setSubmitted] = useState(false);
  const [results, setResults] = useState<{ quizId: number; selectedAnswer: string; correct: boolean }[]>([]);
  const [finished, setFinished] = useState(false);

  const q = items[idx];
  const options = useMemo<string[]>(() => {
    if (!q) return [];
    try {
      const parsed = JSON.parse(q.options);
      return Array.isArray(parsed) ? parsed : [];
    } catch { return []; }
  }, [q]);

  const isMulti = q?.quizType === "MULTI";
  const answered = selected != null && selected.trim() !== "";

  const toggleOption = (opt: string) => {
    if (submitted) return;
    if (!isMulti) { setSelected(opt); return; }
    // 多选：toggle 集合（逗号分隔）
    setSelected((prev) => {
      const set = new Set((prev ?? "").split(",").filter(Boolean));
      if (set.has(opt)) set.delete(opt); else set.add(opt);
      return Array.from(set).sort().join(",");
    });
  };

  const handleSubmit = async () => {
    if (!q || !answered || submitted) return;
    setSubmitted(true);
    const correct = isAnsweredCorrect(q.quizType ?? "SINGLE", q.answer, selected ?? "");
    setResults((prev) => [...prev, { quizId: q.quizId, selectedAnswer: selected ?? "", correct }]);
    // 逐题提交 REVIEW 记录（错题回顾口径，不污染统计；deckId 取错题原卡组）
    try {
      await saveQuizAttempt({
        deckId: q.deckId,
        totalQuestions: 1,
        correctCount: correct ? 1 : 0,
        scorePercent: correct ? 100 : 0,
        answerDetails: JSON.stringify([{ quizId: q.quizId, selectedAnswer: selected, correct }]),
        attemptType: "REVIEW",
      });
    } catch { /* 记录失败不阻塞练习 */ }
  };

  const handleNext = () => {
    if (idx < items.length - 1) {
      setIdx((i) => i + 1);
      setSelected(null);
      setSubmitted(false);
    } else {
      setFinished(true);
    }
  };

  if (finished) {
    const correctCount = results.filter((r) => r.correct).length;
    return (
      <div className="rounded-xl bg-card border border-border/50 shadow-sm p-6 flex flex-col items-center gap-3 text-center">
        <p className="font-brand-heading text-lg font-semibold">回顾完成</p>
        <p className="text-sm text-muted-foreground">
          {items.length} 题回顾完毕，本次答对 {correctCount} 题。回顾记录不计入统计。
        </p>
        <Button size="sm" className="rounded-xl" onClick={onExit}>返回错题本</Button>
      </div>
    );
  }

  if (!q) return null;

  return (
    <div className="rounded-xl bg-card border border-border/50 shadow-sm p-5 flex flex-col gap-4">
      <div className="flex items-center justify-between text-xs text-muted-foreground">
        <span>第 {idx + 1} / {items.length} 题 · 错 {q.errorCount} 次</span>
        <button className="hover:text-foreground transition-colors" onClick={onExit}>退出练习</button>
      </div>
      <p className="text-sm font-medium text-foreground/90 whitespace-pre-wrap">{q.question}</p>
      <div className="flex flex-col gap-2">
        {options.map((opt) => {
          const isSelected = selected?.split(",").includes(opt) ?? false;
          const isCorrectOpt = q.answer.split(",").map((a) => a.trim()).includes(opt.trim());
          return (
            <button
              key={opt}
              type="button"
              onClick={() => toggleOption(opt)}
              className={cn(
                "text-left text-sm rounded-xl border px-3.5 py-2.5 transition-all",
                !submitted && isSelected
                  ? "border-primary bg-primary/10 text-foreground"
                  : "border-border/50 hover:border-primary/30 hover:bg-muted/40",
                submitted && isCorrectOpt && "border-emerald-500 bg-emerald-500/10",
                submitted && isSelected && !isCorrectOpt && "border-red-400 bg-red-500/10",
                submitted && !isSelected && !isCorrectOpt && "opacity-60",
              )}
            >
              {opt}
              {submitted && isCorrectOpt && <span className="text-emerald-600 text-xs ml-2">✓ 正确答案</span>}
              {submitted && isSelected && !isCorrectOpt && <span className="text-red-500 text-xs ml-2">✗ 你的选择</span>}
            </button>
          );
        })}
      </div>
      {submitted && q.explanation && (
        <div className="rounded-lg bg-muted/40 px-3.5 py-2.5 text-xs text-muted-foreground whitespace-pre-wrap">
          <span className="font-medium text-foreground">解析：</span>{q.explanation}
        </div>
      )}
      <div className="flex justify-end gap-2">
        {!submitted ? (
          <Button size="sm" className="rounded-xl" onClick={handleSubmit} disabled={!answered}>
            提交答案
          </Button>
        ) : (
          <Button size="sm" className="rounded-xl" onClick={handleNext}>
            {idx < items.length - 1 ? "下一题" : "完成回顾"}
          </Button>
        )}
      </div>
    </div>
  );
}
