"use client";

import { useCallback, useEffect, useMemo, useState } from "react";
import { useParams, useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth-context";
import {
  listSubjects, listSubjectDocuments, addSubjectDocuments, removeSubjectDocument,
  reorderSubjectDocuments, listDocuments, listErrorBookBySubject, listWeaknessBySubject,
  saveQuizAttempt,
  type SubjectRecord, type DocRecord, type ErrorBookItem, type WeaknessItem,
} from "@/lib/api";
import { QuizView } from "@/components/QuizView";
import { FlashcardView } from "@/components/FlashcardView";
import { ChatRoom } from "@/components/chat/ChatRoom";
import { isAnsweredCorrect } from "@/lib/answerJudge";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { AppShell } from "@/components/shell/AppShell";
import { SubjectSidebarContent } from "@/components/shell/view-panels";
import { toast } from "sonner";
import {
  ArrowLeft, Loader2, FileText, Plus, X, ArrowUp, ArrowDown,
  Layers, ListChecks, MessagesSquare, BarChart3, BookOpen,
} from "lucide-react";

type TabKey = "docs" | "quiz" | "flashcard" | "chat" | "stats";

const TABS: { key: TabKey; label: string; icon: React.ReactNode }[] = [
  { key: "docs", label: "文档", icon: <FileText className="h-4 w-4" /> },
  { key: "quiz", label: "测验", icon: <ListChecks className="h-4 w-4" /> },
  { key: "flashcard", label: "闪卡", icon: <Layers className="h-4 w-4" /> },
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
  const [showAddPanel, setShowAddPanel] = useState(false);
  const [allDocs, setAllDocs] = useState<DocRecord[]>([]);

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
          <span className="text-xs text-muted-foreground shrink-0">{docs.length} 份文档</span>
        </div>
        <nav className="flex items-center gap-1">
          {TABS.map((t) => (
            <Button
              key={t.key}
              variant={tab === t.key ? "default" : "ghost"}
              size="sm"
              className="rounded-xl gap-1.5"
              onClick={() => setTab(t.key)}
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
        ) : tab === "docs" ? (
          <DocsTab
            docs={docs}
            showAddPanel={showAddPanel}
            addableDocs={addableDocs}
            onOpenAddPanel={openAddPanel}
            onCloseAddPanel={() => setShowAddPanel(false)}
            onAdd={handleAdd}
            onRemove={handleRemove}
            onMove={handleMove}
          />
        ) : tab === "quiz" ? (
          <div className="flex-1 min-h-0">
            <QuizView
              docId={null}
              docUuid={null}
              sessionId={null}
              subjectId={subjectId}
              docNameMap={Object.fromEntries(docs.map((d) => [d.id, d.fileName.replace(/\.[^.]+$/, "")]))}
            />
          </div>
        ) : tab === "flashcard" ? (
          <div className="flex-1 min-h-0">
            <FlashcardView
              docId={null}
              docUuid={null}
              sessionId={null}
              subjectId={subjectId}
              docNameMap={Object.fromEntries(docs.map((d) => [d.id, d.fileName.replace(/\.[^.]+$/, "")]))}
            />
          </div>
        ) : tab === "chat" ? (
          <div className="flex-1 min-h-0">
            <ChatRoom docUuid={null} docId={null} subjectId={subjectId} activityType="SUBJECT_CHAT" contextHint={null} />
          </div>
        ) : (
          <StatsTab subjectId={subjectId} />
        )}
      </main>
    </div>
    </AppShell>
  );
}

// ═══════ 文档管理 Tab ═══════

function DocsTab(props: {
  docs: DocRecord[];
  showAddPanel: boolean;
  addableDocs: DocRecord[];
  onOpenAddPanel: () => void;
  onCloseAddPanel: () => void;
  onAdd: (docId: number) => void;
  onRemove: (docId: number) => void;
  onMove: (index: number, dir: -1 | 1) => void;
}) {
  const { docs, showAddPanel, addableDocs, onOpenAddPanel, onCloseAddPanel, onAdd, onRemove, onMove } = props;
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
              <div
                key={d.id}
                className="group flex items-center gap-2 rounded-xl bg-card border border-border/50 shadow-sm px-3 py-2.5"
              >
                <span className="text-xs text-muted-foreground w-5 text-center shrink-0">{i + 1}</span>
                <FileText className="h-4 w-4 text-muted-foreground shrink-0" />
                <span className="text-sm truncate flex-1">{d.fileName}</span>
                <span className="text-xs text-muted-foreground shrink-0">{d.status === "COMPLETED" ? "已处理" : d.status}</span>
                <div className="flex items-center gap-0.5 opacity-0 group-hover:opacity-100 transition-opacity shrink-0">
                  <Button variant="ghost" size="icon" className="h-7 w-7" disabled={i === 0} onClick={() => onMove(i, -1)}>
                    <ArrowUp className="h-3.5 w-3.5" />
                  </Button>
                  <Button variant="ghost" size="icon" className="h-7 w-7" disabled={i === docs.length - 1} onClick={() => onMove(i, 1)}>
                    <ArrowDown className="h-3.5 w-3.5" />
                  </Button>
                  <Button variant="ghost" size="icon" className="h-7 w-7 text-destructive hover:text-destructive" onClick={() => onRemove(d.id)}>
                    <X className="h-3.5 w-3.5" />
                  </Button>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
}

// ═══════ 统计 Tab（学科级错题本 + 薄弱度） ═══════

function StatsTab({ subjectId }: { subjectId: number }) {
  const [errorBook, setErrorBook] = useState<ErrorBookItem[]>([]);
  const [weakness, setWeakness] = useState<WeaknessItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [practicing, setPracticing] = useState(false);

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
                <div key={w.deckId} className="flex items-center gap-3">
                  <span className="text-xs text-muted-foreground w-24 truncate">卡组 #{w.deckId}</span>
                  <div className="flex-1 h-2 rounded-full bg-muted overflow-hidden">
                    <div
                      className={`h-full rounded-full ${w.accuracyRate >= 80 ? "bg-lime-500" : w.accuracyRate >= 60 ? "bg-amber-500" : "bg-red-500"}`}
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
              {errorBook.map((q) => (
                <details key={q.quizId} className="rounded-xl bg-card border border-border/50 shadow-sm px-4 py-3">
                  <summary className="text-sm cursor-pointer select-none">
                    <span className="text-destructive text-xs mr-2">错 {q.errorCount} 次</span>
                    {q.question}
                  </summary>
                  <div className="mt-2 text-xs text-muted-foreground whitespace-pre-wrap">
                    <div className="mb-1"><span className="font-medium text-foreground">正确答案：</span>{q.answer}</div>
                    {q.explanation && <div><span className="font-medium text-foreground">解析：</span>{q.explanation}</div>}
                  </div>
                </details>
              ))}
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
                submitted && isCorrectOpt && "border-lime-500 bg-lime-500/10",
                submitted && isSelected && !isCorrectOpt && "border-red-400 bg-red-500/10",
                submitted && !isSelected && !isCorrectOpt && "opacity-60",
              )}
            >
              {opt}
              {submitted && isCorrectOpt && <span className="text-lime-600 text-xs ml-2">✓ 正确答案</span>}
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
