"use client";

import { useCallback, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth-context";
import {
  listSubjects, createSubject, updateSubject, deleteSubject,
  type SubjectRecord,
} from "@/lib/api";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { AppShell } from "@/components/shell/AppShell";
import { SubjectSidebarContent } from "@/components/shell/view-panels";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { toast } from "sonner";
import {
  ArrowLeft, Plus, Loader2, BookOpen, Trash2, Pencil, Check, X, GraduationCap,
} from "lucide-react";

const SUBJECT_COLORS = ["#c2410c", "#0f766e", "#1d4ed8", "#a16207", "#7c3aed", "#be185d"];

export default function SubjectsPage() {
  const auth = useAuth();
  const router = useRouter();
  const [subjects, setSubjects] = useState<SubjectRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState("");
  const [newColor, setNewColor] = useState(SUBJECT_COLORS[0]);
  const [editingId, setEditingId] = useState<number | null>(null);
  const [editName, setEditName] = useState("");
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  // 侧栏「新建学科」快捷入口（sessionStorage pending action，跨导航可靠）
  useEffect(() => {
    try {
      if (sessionStorage.getItem("edumerge_subject_action") === "new") {
        sessionStorage.removeItem("edumerge_subject_action");
        setCreating(true);
      }
    } catch { /* ignore */ }
  }, []);

  useEffect(() => {
    if (!auth.loading && !auth.token) router.replace("/login");
  }, [auth.loading, auth.token, router]);

  const reload = useCallback(async () => {
    try {
      setSubjects(await listSubjects());
    } catch {
      toast.error("加载学科空间失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (auth.token) reload();
  }, [auth.token, reload]);

  if (auth.loading || !auth.token) {
    return (
      <div className="flex h-full items-center justify-center">
        <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
      </div>
    );
  }

  const handleCreate = async () => {
    const name = newName.trim();
    if (!name) { toast.error("请输入学科名称"); return; }
    try {
      await createSubject({ name, color: newColor });
      toast.success("学科空间已创建");
      setNewName("");
      setCreating(false);
      reload();
    } catch {
      toast.error("创建失败");
    }
  };

  const handleRename = async (id: number) => {
    const name = editName.trim();
    if (!name) { setEditingId(null); return; }
    try {
      await updateSubject(id, { name });
      toast.success("已重命名");
      setEditingId(null);
      reload();
    } catch {
      toast.error("重命名失败");
    }
  };

  const handleDelete = async (s: SubjectRecord) => {
    const ok = await confirm({
      title: `删除学科「${s.name}」？`,
      description: "文档本体不会被删除，仅解除组织关系，可随时重新组织。",
      confirmLabel: "删除",
      destructive: true,
    });
    if (!ok) return;
    try {
      await deleteSubject(s.id);
      toast.success("学科空间已删除");
      reload();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "删除失败");
    }
  };

  return (
    <AppShell sidebar={<SubjectSidebarContent />}>
    <div className="flex flex-col h-full">
      <header className="flex items-center justify-between px-4 py-2 border-b border-border/50 bg-background/50 backdrop-blur shrink-0">
        <div className="flex items-center gap-3">
          <Button variant="ghost" size="icon" className="h-8 w-8 rounded-lg md:hidden" onClick={() => router.push("/")}>
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <h1 className="font-brand-heading text-lg font-semibold">学科空间</h1>
        </div>
        <Button size="sm" className="rounded-xl gap-1.5" onClick={() => setCreating(true)}>
          <Plus className="h-4 w-4" /> 新建学科
        </Button>
      </header>

      <main id="main-content" tabIndex={-1} className="flex-1 overflow-y-auto px-4 sm:px-8 py-6 outline-none">
        {creating && (
          <div className="mb-6 rounded-2xl bg-card border border-border/50 shadow-sm p-4 flex flex-col gap-3 max-w-xl">
            <div className="text-sm font-medium">新建学科空间</div>
            <Input
              autoFocus
              placeholder="如：408 计算机学科基础"
              value={newName}
              onChange={(e) => setNewName(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && handleCreate()}
            />
            <div className="flex items-center gap-2">
              <span className="text-xs text-muted-foreground">标识色</span>
              {SUBJECT_COLORS.map((c) => (
                <button
                  key={c}
                  className="h-5 w-5 rounded-full border-2 transition-transform hover:scale-110"
                  style={{ backgroundColor: c, borderColor: newColor === c ? c : "transparent", outline: newColor === c ? `2px solid ${c}55` : "none" }}
                  onClick={() => setNewColor(c)}
                  aria-label={`颜色 ${c}`}
                />
              ))}
            </div>
            <div className="flex gap-2 justify-end">
              <Button variant="ghost" size="sm" onClick={() => setCreating(false)}>取消</Button>
              <Button size="sm" onClick={handleCreate}>创建</Button>
            </div>
          </div>
        )}

        {loading ? (
          <div className="flex items-center justify-center py-20">
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
          </div>
        ) : subjects.length === 0 ? (
          <div className="flex flex-col items-center justify-center py-24 text-center gap-3">
            <GraduationCap className="h-10 w-10 text-muted-foreground/50" />
            <p className="text-sm text-muted-foreground">还没有学科空间。创建一个，把多份学习文档组织成一门课。</p>
            <Button size="sm" className="rounded-xl gap-1.5" onClick={() => setCreating(true)}>
              <Plus className="h-4 w-4" /> 新建学科
            </Button>
          </div>
        ) : (
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4 max-w-6xl">
            {subjects.map((s) => (
              <div
                key={s.id}
                className="group rounded-2xl bg-card border border-border/50 shadow-sm hover:shadow-md transition-shadow duration-200 p-4 cursor-pointer flex flex-col gap-3"
                onClick={() => router.push(`/subjects/${s.id}`)}
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="flex items-center gap-2.5 min-w-0">
                    <span
                      className="h-8 w-8 rounded-xl flex items-center justify-center shrink-0 text-white"
                      style={{ backgroundColor: s.color || "#c2410c" }}
                    >
                      <BookOpen className="h-4 w-4" />
                    </span>
                    {editingId === s.id ? (
                      <div className="flex items-center gap-1" onClick={(e) => e.stopPropagation()}>
                        <Input
                          autoFocus
                          className="h-7 text-sm w-36"
                          value={editName}
                          onChange={(e) => setEditName(e.target.value)}
                          onKeyDown={(e) => { if (e.key === "Enter") handleRename(s.id); if (e.key === "Escape") setEditingId(null); }}
                        />
                        <Button variant="ghost" size="icon" className="h-7 w-7" onClick={() => handleRename(s.id)}><Check className="h-3.5 w-3.5" /></Button>
                        <Button variant="ghost" size="icon" className="h-7 w-7" onClick={() => setEditingId(null)}><X className="h-3.5 w-3.5" /></Button>
                      </div>
                    ) : (
                      <div className="min-w-0">
                        <div className="font-medium text-sm truncate">{s.name}</div>
                        <div className="text-xs text-muted-foreground">
                          {s.isDefault ? "默认空间 · " : ""}{s.documentCount} 份文档
                        </div>
                      </div>
                    )}
                  </div>
                  {!s.isDefault && editingId !== s.id && (
                    <div className="flex items-center gap-0.5 opacity-0 max-md:opacity-100 group-hover:opacity-100 transition-opacity" onClick={(e) => e.stopPropagation()}>
                      <Button variant="ghost" size="icon" className="h-7 w-7 max-md:h-11 max-md:w-11" onClick={() => { setEditingId(s.id); setEditName(s.name); }}>
                        <Pencil className="h-3.5 w-3.5" />
                      </Button>
                      <Button variant="ghost" size="icon" className="h-7 w-7 max-md:h-11 max-md:w-11 text-destructive hover:text-destructive" onClick={() => handleDelete(s)}>
                        <Trash2 className="h-3.5 w-3.5" />
                      </Button>
                    </div>
                  )}
                </div>
                {s.description && <p className="text-xs text-muted-foreground line-clamp-2">{s.description}</p>}
              </div>
            ))}
          </div>
        )}
      </main>
      {confirmDialog}
    </div>
    </AppShell>
  );
}
