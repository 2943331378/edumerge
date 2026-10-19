"use client";

import { useEffect, useState, useCallback, useRef, useMemo } from "react";
import dynamic from "next/dynamic";
import { cn } from "@/lib/utils";
import { BrandMark } from "@/components/BrandMark";
import { Button } from "@/components/ui/button";
import { ThemeToggle } from "@/components/theme-toggle";
import { useMediaQuery } from "@/hooks/useMediaQuery";
import { ExamModeToggle } from "@/components/ExamModeToggle";
import { AppSidebar, type UploadedDoc, type FolderInfo } from "@/components/app-sidebar";
import { NotificationBell } from "@/components/NotificationBell";
import { AppShell } from "@/components/shell/AppShell";
import { useShell } from "@/components/shell/shell-context";
import { listFolders, createFolder, deleteFolder, updateFolder, moveDocumentToFolder, updateStudyProfile, getStudyProfile } from "@/lib/api";
import { LearningPath, type StepDef } from "@/components/learning-path";
import { DocumentOutlineView } from "@/components/DocumentOutlineView";
import { ErrorBoundary } from "@/components/ErrorBoundary";
import { TodayActionCard } from "@/components/TodayActionCard";
import { ShortcutsHelp } from "@/components/ShortcutsHelp";
import { OnboardingTour, isOnboardingDone } from "@/components/OnboardingTour";
import { StepHint, isStepHintDismissed, dismissStepHint } from "@/components/StepHint";
import { useAuth } from "@/lib/auth-context";
import { cleanStaleEntries } from "@/lib/progressStorage";
import { useGlobalKeyboard } from "@/hooks/useGlobalKeyboard";
import { useSessionState } from "@/hooks/useSessionState";
import { useStepNavigation } from "@/hooks/useStepNavigation";
import { useUploadState, type UploadCompleteInfo } from "@/hooks/useUploadState";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { track } from "@/lib/analytics";
import { toast } from "sonner";
import {
  Upload, NotebookText, GitFork, Layers, HelpCircle,
  MessageSquare, ChevronLeft, ChevronRight,
  FileText, Loader2, X, Menu, Search, LogOut, User, BookOpen,
  CheckCircle2, Folder, PanelLeftClose, SlidersHorizontal, RotateCw, AlertTriangle,
} from "lucide-react";

/** 步骤视图懒加载占位 — 只在实际进入该步骤时下载对应 chunk */
function LazyViewFallback() {
  return (
    <div className="flex flex-1 items-center justify-center py-10">
      <Loader2 className="h-5 w-5 animate-spin text-muted-foreground/50" />
    </div>
  );
}

// 重型步骤视图/聊天/看板按需加载，避免首屏把 Mermaid、KaTeX、Markdown、模考全部打进主包
const StudyNoteView = dynamic(() => import("@/components/StudyNoteView").then((m) => m.StudyNoteView), { ssr: false, loading: LazyViewFallback });
const MindMapView = dynamic(() => import("@/components/MindMapView").then((m) => m.MindMapView), { ssr: false, loading: LazyViewFallback });
const FlashcardView = dynamic(() => import("@/components/FlashcardView").then((m) => m.FlashcardView), { ssr: false, loading: LazyViewFallback });
const QuizView = dynamic(() => import("@/components/QuizView").then((m) => m.QuizView), { ssr: false, loading: LazyViewFallback });
const FlowNoteView = dynamic(() => import("@/components/FlowNoteView").then((m) => m.FlowNoteView), { ssr: false, loading: LazyViewFallback });
const KnowledgeGraphPage = dynamic(() => import("@/components/KnowledgeGraphPage").then((m) => m.KnowledgeGraphPage), { ssr: false, loading: LazyViewFallback });
const TutorWorkspace = dynamic(() => import("@/components/chat/TutorWorkspace").then((m) => m.TutorWorkspace), { ssr: false, loading: () => null });
const StatsDashboard = dynamic(() => import("@/components/StatsDashboard").then((m) => m.StatsDashboard), { ssr: false, loading: LazyViewFallback });
const ModelSettingsDialog = dynamic(() => import("@/components/ModelSettingsDialog").then((m) => m.ModelSettingsDialog), { ssr: false, loading: () => null });
const LectureGenerateModal = dynamic(() => import("@/components/lecture/LectureGenerateModal").then((m) => m.LectureGenerateModal), { ssr: false, loading: () => null });
const LectureViewModal = dynamic(() => import("@/components/lecture/LectureGenerateModal").then((m) => m.LectureViewModal), { ssr: false, loading: () => null });
const LectureListModal = dynamic(() => import("@/components/lecture/LectureListModal").then((m) => m.LectureListModal), { ssr: false, loading: () => null });

const STEPS: StepDef[] = [
  { id: 1, label: "文档大纲", icon: Upload },
  { id: 2, label: "生成笔记", icon: NotebookText },
  { id: 3, label: "查看导图", icon: GitFork },
  { id: 4, label: "练卡片",   icon: Layers },
  { id: 5, label: "做测验",   icon: HelpCircle },
  { id: 6, label: "学习日志", icon: BookOpen },
];

const STEP_ACTIVITY_MAP: Record<number, string | null> = {
  1: null,
  2: "notes",
  3: "mindmap",
  4: "flashcards",
  5: "quiz",
  6: "flownote",
};

const EMPTY_STEPS = new Set<number>();

/** 大纲生成类型 → 目标步骤映射 */
const OUTLINE_STEP_MAP: Record<string, number> = {
  note: 2,
  mindmap: 3,
  flashcard: 4,
  quiz: 5,
};

/** 处理阶段定义 */
const PROCESSING_STAGES = [
  { key: "UPLOADING", label: "上传", desc: "接收文件" },
  { key: "PROCESSING", label: "解析", desc: "提取文本 & 向量化" },
  { key: "COMPLETED", label: "就绪", desc: "可以开始学习" },
] as const;

/** 等待时的轻松文案 */
const PROCESSING_TIPS = [
  "AI 正在逐页阅读你的文档",
  "正在把文档拆解成知识碎片",
  "向量化进行中，让机器也能「理解」文字",
  "处理完成后可以生成笔记、闪卡、测验",
  "每个文本片段都会被转化为 1024 维向量",
  "文档越复杂，拆解越精细",
];

/** 文档处理进度卡片 */
function ProcessingStatusCard({ fileName, status, chunkCount }: {
  fileName: string;
  status: string;
  chunkCount: number | null;
}) {
  const activeIdx = status === "UPLOADING" ? 0 : status === "COMPLETED" ? 2 : 1;
  const [tipIdx, setTipIdx] = useState(() => Math.floor(Math.random() * PROCESSING_TIPS.length));
  useEffect(() => {
    if (status === "COMPLETED") return;
    const t = setInterval(() => setTipIdx((v) => (v + 1) % PROCESSING_TIPS.length), 3500);
    return () => clearInterval(t);
  }, [status]);

  return (
    <div className="w-full max-w-sm">
      {/* 主卡片 */}
      <div className="relative overflow-hidden rounded-2xl border border-amber-200/40 dark:border-amber-500/10 bg-gradient-to-b from-amber-50/80 to-orange-50/40 dark:from-amber-950/20 dark:to-orange-950/10 p-6">
        {/* 背景装饰 */}
        <div className="absolute top-0 right-0 w-32 h-32 bg-gradient-to-bl from-amber-200/20 dark:from-amber-500/5 to-transparent rounded-bl-full" />
        <div className="absolute bottom-0 left-0 w-24 h-24 bg-gradient-to-tr from-orange-200/15 dark:from-orange-500/5 to-transparent rounded-tr-full" />

        {/* 文件名 */}
        <div className="relative text-center mb-6">
          <p className="text-xs text-amber-600/60 dark:text-amber-400/40 uppercase tracking-wider font-medium mb-1">处理中</p>
          <h3 className="text-sm font-brand-heading text-foreground truncate px-4">
            {fileName}
          </h3>
        </div>

        {/* 中央动画区域 — 精简为 2 个常驻动画（外轨道 + 中心呼吸），降低移动端注意力税与耗电 */}
        <div className="relative flex items-center justify-center h-28 mb-6">
          {/* 轨道环 */}
          <div className="absolute inset-0 flex items-center justify-center">
            <div className="w-24 h-24 rounded-full border border-dashed border-amber-300/30 dark:border-amber-500/15 animate-[spin_12s_linear_infinite]" />
          </div>
          {/* 中心图标 */}
          <div className="relative z-10">
            <div className="h-14 w-14 rounded-xl bg-muted dark:bg-muted flex items-center justify-center shadow-sm">
              {status === "COMPLETED" ? (
                <CheckCircle2 className="h-6 w-6 text-lime-600 dark:text-lime-400" />
              ) : (
                <FileText className="h-6 w-6 text-blue-400 animate-pulse" />
              )}
            </div>
          </div>
        </div>

        {/* 垂直步骤 */}
        <div className="relative space-y-0">
          {PROCESSING_STAGES.map((stage, i) => {
            const isActive = i === activeIdx;
            const isDone = i < activeIdx;
            const isLast = i === PROCESSING_STAGES.length - 1;
            return (
              <div key={stage.key} className="flex items-start gap-3">
                {/* 竖线 + 圆点 */}
                <div className="flex flex-col items-center">
                  <div className={cn(
                    "w-2 h-2 rounded-full transition-all duration-500 shrink-0",
                    isDone ? "bg-lime-500 dark:bg-lime-400" : isActive ? "bg-blue-400 dark:bg-blue-400 shadow-sm shadow-blue-400/30" : "bg-muted-foreground/15",
                  )} />
                  {!isLast && (
                    <div className={cn(
                      "w-px h-6 transition-colors duration-500",
                      isDone ? "bg-lime-300 dark:bg-lime-700" : "bg-muted-foreground/10",
                    )} />
                  )}
                </div>
                {/* 文字 */}
                <div className="pb-4 -mt-0.5">
                  <p className={cn(
                    "text-xs font-medium transition-colors duration-300",
                    isActive ? "text-blue-600 dark:text-blue-300" : isDone ? "text-lime-700 dark:text-lime-400" : "text-muted-foreground/40",
                  )}>
                    {stage.label}
                    <span className={cn(
                      "ml-1.5 font-normal",
                      isActive ? "text-blue-500/60 dark:text-blue-400/50" : isDone ? "text-lime-600/50 dark:text-lime-400/40" : "text-muted-foreground/25",
                    )}>
                      {stage.desc}
                    </span>
                  </p>
                  {/* 阶段提示 */}
                  {isActive && (
                    <p className="text-[10px] text-amber-600/40 dark:text-amber-400/30 mt-0.5">
                      {stage.key === "UPLOADING" ? "正在接收文件..." : stage.key === "PROCESSING" ? "提取文本 & 向量化中..." : "所有处理已完成"}
                    </p>
                  )}
                </div>
              </div>
            );
          })}
        </div>

        {/* chunk 计数 */}
        {chunkCount != null && chunkCount > 0 && (
          <div className="flex items-center justify-center gap-2 py-2 px-3 rounded-lg bg-amber-100/40 dark:bg-amber-900/10 border border-amber-200/30 dark:border-amber-500/10">
            <Layers className="h-3 w-3 text-amber-600/50 dark:text-amber-400/40" />
            <p className="text-xs text-amber-700/70 dark:text-amber-300/50">
              已切分 <span className="font-semibold text-amber-800 dark:text-amber-200">{chunkCount}</span> 个文本片段
            </p>
          </div>
        )}
      </div>

      {/* 轮播文案 */}
      {status !== "COMPLETED" && (
        <p className="text-center text-xs text-muted-foreground/40 mt-4 animate-in fade-in duration-500" key={tipIdx}>
          {PROCESSING_TIPS[tipIdx]}
        </p>
      )}
    </div>
  );
}

export default function HomePage() {
  const auth = useAuth();
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  const { currentStep, setCurrentStep, goStep, goNext, goPrev } = useStepNavigation();

  const {
    sessions, activeSession, setActiveSession, sessionCache, loadSessions, updateSessionCache, updateSessionCacheFor,
    handleSelectSession, handleDeleteDocument, handleRetryDocument, handleRenameDocument,
    sessionsLoading,
    sessionsError,
  } = useSessionState(() => setCurrentStep(1));

  const { collapsed, toggleCollapsed } = useShell();
  const [chatOpen, setChatOpen] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [modelSettingsOpen, setModelSettingsOpen] = useState(false);
  const [chatContext, setChatContext] = useState("");
  const [tutorPinned, setTutorPinned] = useState(() =>
    typeof window !== "undefined" && localStorage.getItem("tutor_docked") === "1"
  );
  const isDockEligible = useMediaQuery("(min-width: 1280px)");
  const tutorMode = tutorPinned && isDockEligible ? "docked" : "overlay";
  const [showKnowledgeGraph, setShowKnowledgeGraph] = useState(false);
  const [lecturePanelOpen, setLecturePanelOpen] = useState(false);
  const [lectureViewId, setLectureViewId] = useState<number | null>(null);
  const [lectureListOpen, setLectureListOpen] = useState(false);
  const [docSearch, setDocSearch] = useState("");
  const [dragOver, setDragOver] = useState(false);
  const [userMenuOpen, setUserMenuOpen] = useState(false);
  const [folders, setFolders] = useState<FolderInfo[]>([]);
  const [folderSuggestion, setFolderSuggestion] = useState<{
    fileName: string;
    sessionId: number;
  } | null>(null);
  const folderSuggestionTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const userMenuRef = useRef<HTMLDivElement>(null);

  // ===== Exam mode state =====
  const [docModeMap, setDocModeMap] = useState<Map<number, { studyMode: string; examTrack: string | null }>>(new Map());

  const handleStudyModeChange = useCallback(async (sessionId: number, mode: string) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      await updateStudyProfile(session.docId, { studyMode: mode });
      setDocModeMap((prev) => {
        const next = new Map(prev);
        const current = next.get(session.docId) || { studyMode: "UNDERSTAND", examTrack: null };
        next.set(session.docId, { ...current, studyMode: mode });
        return next;
      });
      toast.success(mode === "EXAM" ? "已切换为应试模式" : "已切换为理解模式");
    } catch {
      toast.error("模式切换失败");
    }
  }, [sessions]);

  const handleExamTrackChange = useCallback(async (sessionId: number, track: string) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      await updateStudyProfile(session.docId, { examTrack: track });
      setDocModeMap((prev) => {
        const next = new Map(prev);
        const current = next.get(session.docId) || { studyMode: "EXAM", examTrack: null };
        next.set(session.docId, { ...current, examTrack: track, studyMode: "EXAM" });
        return next;
      });
    } catch {
      toast.error("赛道设置失败");
    }
  }, [sessions]);

  // Load study profile when active session changes
  useEffect(() => {
    const docId = activeSession?.docId;
    if (!docId || docModeMap.has(docId)) return;
    let cancelled = false;
    getStudyProfile(docId).then((profile) => {
      if (cancelled) return;
      setDocModeMap((prev) => {
        const next = new Map(prev);
        next.set(docId, { studyMode: profile.studyMode || "UNDERSTAND", examTrack: profile.examTrack || null });
        return next;
      });
    }).catch(() => {});
    return () => { cancelled = true; };
  }, [activeSession?.docId, docModeMap]);

  const activeDocMode = activeSession?.docId ? docModeMap.get(activeSession.docId) || { studyMode: "UNDERSTAND", examTrack: null } : { studyMode: "UNDERSTAND", examTrack: null };

  // Enrich sidebar docs with study mode
  const sidebarDocs: UploadedDoc[] = (() => {
    const docs = sessions.map((s) => ({
      id: String(s.id),
      sessionId: s.id,
      name: s.fileName ?? s.title,
      size: 0,
      status: (s.docStatus === "COMPLETED" ? "done" : s.docStatus === "FAILED" ? "error" : s.docStatus === "PROCESSING" ? "processing" : "uploading") as UploadedDoc["status"],
      chunks: s.chunkCount ?? 0,
      fileType: s.fileType ?? null,
      pageCount: s.pageCount ?? null,
      folderId: s.folderId ?? null,
      archived: s.archived ?? 0,
      studyMode: s.docId ? docModeMap.get(s.docId)?.studyMode || null : null,
      examTrack: s.docId ? docModeMap.get(s.docId)?.examTrack || null : null,
    }));
    if (!docSearch) return docs;
    const q = docSearch.toLowerCase();
    return docs.filter((d) => d.name.toLowerCase().includes(q));
  })();

  // Load folders
  const loadFolders = useCallback(async () => {
    try {
      const list = await listFolders();
      setFolders(list.map((f) => ({ id: f.id, name: f.name, color: f.color, docCount: f.docCount })));
    } catch { toast.error("加载文件夹失败"); }
  }, []);

  useEffect(() => {
    const t = setTimeout(loadFolders, 0);
    return () => clearTimeout(t);
  }, [loadFolders]);

  // Folder suggestion after upload
  const dismissFolderSuggestion = useCallback(() => {
    if (folderSuggestionTimer.current) {
      clearTimeout(folderSuggestionTimer.current);
      folderSuggestionTimer.current = null;
    }
    setFolderSuggestion(null);
  }, []);

  const handleUploadComplete = useCallback((info: UploadCompleteInfo) => {
    // Only show suggestion if there are existing folders
    if (folders.length === 0) return;
    // Clear any existing timer
    if (folderSuggestionTimer.current) clearTimeout(folderSuggestionTimer.current);
    setFolderSuggestion({ fileName: info.fileName, sessionId: info.sessionId });
    folderSuggestionTimer.current = setTimeout(() => {
      setFolderSuggestion(null);
      folderSuggestionTimer.current = null;
    }, 10000);
  }, [folders]);

  const handleSuggestionMove = useCallback(async (folderId: number | null) => {
    if (!folderSuggestion) return;
    if (folderId != null) {
      const session = sessions.find((s) => s.id === folderSuggestion.sessionId);
      if (session?.docId) {
        try {
          await moveDocumentToFolder(session.docId, folderId);
          await loadSessions();
          await loadFolders();
          toast.success("已移入文件夹");
        } catch {
          toast.error("移动失败");
        }
      }
    }
    dismissFolderSuggestion();
  }, [folderSuggestion, sessions, loadSessions, loadFolders, dismissFolderSuggestion]);

  const { uploading, uploadProgress, handleUpload, cancelUpload } = useUploadState(
    loadSessions,
    setActiveSession,
    setCurrentStep,
    handleUploadComplete,
    !!activeSession,
  );

  // Folder CRUD callbacks
  const handleCreateFolder = useCallback(async (name: string, color: string) => {
    try {
      await createFolder({ name, color });
      await loadFolders();
    } catch {
      toast.error("创建文件夹失败");
    }
  }, [loadFolders]);

  const handleDeleteFolder = useCallback(async (folderId: number) => {
    try {
      await deleteFolder(folderId);
      await loadFolders();
      await loadSessions(); // documents moved back to root
    } catch {
      toast.error("删除文件夹失败");
    }
  }, [loadFolders, loadSessions]);

  const handleRenameFolder = useCallback(async (folderId: number, name: string) => {
    try {
      await updateFolder(folderId, { name });
      await loadFolders();
    } catch {
      toast.error("重命名失败");
    }
  }, [loadFolders]);

  const handleUpdateFolderColor = useCallback(async (folderId: number, color: string) => {
    try {
      await updateFolder(folderId, { color });
      await loadFolders();
    } catch {
      toast.error("更新颜色失败");
    }
  }, [loadFolders]);

  const handleArchiveDocument = useCallback(async (sessionId: number) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      const { toggleArchiveDocument } = await import("@/lib/api");
      const archived = await toggleArchiveDocument(session.docId);
      toast.success(archived ? "文档已归档" : "已取消归档");
      await loadSessions();
    } catch {
      toast.error("操作失败");
    }
  }, [sessions, loadSessions]);

  const handleReorderFolders = useCallback(async (orderedIds: number[]) => {
    try {
      await Promise.all(orderedIds.map((id, idx) => updateFolder(id, { sortOrder: idx })));
      await loadFolders();
    } catch {
      toast.error("排序失败");
    }
  }, [loadFolders]);

  const handleMoveDocument = useCallback(async (sessionId: number, folderId: number | null) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      await moveDocumentToFolder(session.docId, folderId);
      await loadSessions();
      await loadFolders(); // update doc counts
    } catch {
      toast.error("移动文档失败");
    }
  }, [sessions, loadSessions, loadFolders]);

  // 桌面端用侧边面板，移动端跳转全屏页面
  const openDashboard = useCallback(() => {
    if (window.innerWidth >= 768) {
      setUserMenuOpen((v) => !v);
    } else {
      window.location.href = "/dashboard";
    }
  }, []);

  // 窗口缩放到移动端时自动关闭侧边面板
  useEffect(() => {
    const handleResize = () => {
      if (window.innerWidth < 768 && userMenuOpen) {
        setUserMenuOpen(false);
      }
    };
    window.addEventListener("resize", handleResize);
    return () => window.removeEventListener("resize", handleResize);
  }, [userMenuOpen]);

  // User menu: Escape to close + focus trap
  useEffect(() => {
    if (!userMenuOpen || !userMenuRef.current) return;
    const panel = userMenuRef.current;
    const focusable = panel.querySelectorAll<HTMLElement>(
      'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
    );
    if (focusable.length > 0) focusable[0].focus();

    const handleKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        setUserMenuOpen(false);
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
  }, [userMenuOpen]);

  // Clean stale localStorage progress entries on mount
  useEffect(() => { cleanStaleEntries(); }, []);

  // Cleanup folder suggestion timer on unmount
  useEffect(() => {
    return () => {
      if (folderSuggestionTimer.current) clearTimeout(folderSuggestionTimer.current);
    };
  }, []);

  // Onboarding tour — show on first login with 2s delay (per-user, skippable)
  const [tourOpen, setTourOpen] = useState(false);
  useEffect(() => {
    if (!auth.loading && auth.token && !isOnboardingDone(auth.user?.id)) {
      const timer = setTimeout(() => setTourOpen(true), 2000);
      return () => clearTimeout(timer);
    }
  }, [auth.loading, auth.token, auth.user?.id]);

  // Derive current session's state from cache
  const activeCache = activeSession ? sessionCache.get(activeSession.id) : undefined;
  const note = activeCache?.note ?? null;
  const completedSteps = activeCache?.completedSteps ?? EMPTY_STEPS;

  // 生成中的步骤集合 — 缓存层任务状态跨步骤/跨挂载可见（呼吸环指示）
  const generatingSteps = useMemo(() => {
    const s = new Set<number>();
    if (activeCache?.noteGenerating) s.add(2);
    if (activeCache?.mindMapGenerating) s.add(3);
    if (activeCache?.flashcardGenerating) s.add(4);
    if (activeCache?.quizGenerating) s.add(5);
    return s;
  }, [
    activeCache?.noteGenerating,
    activeCache?.mindMapGenerating,
    activeCache?.flashcardGenerating,
    activeCache?.quizGenerating,
  ]);

  // Step hints — show contextual hint on first visit to each step
  const [stepHintVisible, setStepHintVisible] = useState(false);
  useEffect(() => {
    // Auto-hide if step already has content (user already knows how it works)
    const hasContent =
      (currentStep === 1 && !!activeSession) ||
      (currentStep === 2 && !!note) ||
      (currentStep >= 3 && completedSteps.has(currentStep));
    if (hasContent) {
      dismissStepHint(currentStep);
      setStepHintVisible(false);
    } else {
      setStepHintVisible(!isStepHintDismissed(currentStep));
    }
  }, [currentStep, activeSession, note, sessionCache, completedSteps]);
  const dismissHint = () => {
    dismissStepHint(currentStep);
    setStepHintVisible(false);
  };

  // 大纲底部工具栏 → 导航到目标步骤并传递选中章节
  // ts: 触发时间戳，View 侧用"新鲜度校验"兜底历史残留 trigger（见各 View 的 generateTrigger effect）
  const outlineCounterRef = useRef(0);
  const handleOutlineGenerate = useCallback((
    type: "note" | "mindmap" | "flashcard" | "quiz" | "lecture",
    sectionContext: string,
    startChunk?: number,
    endChunk?: number,
    sectionIds?: string[],
  ) => {
    outlineCounterRef.current++;
    const trigger = { type, counter: outlineCounterRef.current, ts: Date.now() };
    updateSessionCache({
      sectionContext,
      startChunk,
      endChunk,
      lectureSectionIds: type === "lecture" ? sectionIds : undefined,
      outlineGenerateTrigger: type === "lecture" ? undefined : trigger,
    });
    if (type === "lecture") {
      setLecturePanelOpen(true);
      return;
    }
    const targetStep = OUTLINE_STEP_MAP[type];
    if (targetStep) setCurrentStep(targetStep);
  }, [setCurrentStep, updateSessionCache]);

  /** 消费并清除大纲触发生成标志 — 防止残留 trigger 在后续进入页面时误触发生成 */
  const consumeOutlineTrigger = useCallback(() => {
    updateSessionCache({ outlineGenerateTrigger: undefined });
  }, [updateSessionCache]);

  useEffect(() => {
    const t = setTimeout(loadSessions, 0);
    return () => clearTimeout(t);
  }, [loadSessions]);

  // Auth guard: redirect to landing page if not authenticated
  useEffect(() => {
    if (!auth.loading && !auth.token) {
      window.location.href = "/landing";
    }
  }, [auth.loading, auth.token]);

  // 处理从看板页面带回的待执行操作
  useEffect(() => {
    if (sessions.length === 0) return;
    const pending = sessionStorage.getItem("edumerge_pending_action");
    if (!pending) return;
    sessionStorage.removeItem("edumerge_pending_action");
    try {
      if (pending === "upload") {
        fileInputRef.current?.click();
      } else {
        const action = JSON.parse(pending);
        if (action.step) {
          setCurrentStep(action.step);
          if (action.docId) {
            const s = sessions.find((x) => x.docId === action.docId);
            if (s) setActiveSession(s);
          }
        } else if (action.knowledgeGraph) {
          setShowKnowledgeGraph(true);
        }
      }
    } catch { /* ignore */ }
  }, [sessions, setActiveSession, setCurrentStep]);

  // 深链直达：/?doc=&step=&graph= — 学科页「进入学习」、看板快捷操作等入口。
  // 消费后清 URL 防刷新重复触发；sessionStorage pending action 仍作兜底（语义不变）。
  useEffect(() => {
    if (sessions.length === 0) return;
    if (typeof window === "undefined") return;
    const params = new URLSearchParams(window.location.search);
    const docParam = params.get("doc");
    const stepParam = Number(params.get("step"));
    const graphParam = params.get("graph");
    if (!docParam && !stepParam && !graphParam) return;
    window.history.replaceState(null, "", window.location.pathname);
    try { sessionStorage.removeItem("edumerge_pending_action"); } catch { /* ignore */ }
    if (graphParam === "1") {
      setShowKnowledgeGraph(true);
      return;
    }
    if (docParam) {
      const s = sessions.find((x) => String(x.docId) === docParam);
      if (s) setActiveSession(s);
    }
    if (stepParam >= 1 && stepParam <= STEPS.length) setCurrentStep(stepParam);
  }, [sessions, setActiveSession, setCurrentStep]);

  // 文档向量化异步处理中，自适应轮询（处理中 2s，空闲停止）
  // 15 分钟上限：避免后端卡死时无限“假加载”，到上限后给出明确出口
  const pollStartedAtRef = useRef<number | null>(null);
  const pollTimeoutNotifiedRef = useRef(false);
  useEffect(() => {
    const hasPending = sessions.some(
      (s) => s.docStatus && s.docStatus !== "COMPLETED" && s.docStatus !== "FAILED",
    );
    if (!hasPending) {
      pollStartedAtRef.current = null;
      pollTimeoutNotifiedRef.current = false;
      return;
    }
    if (pollStartedAtRef.current === null) pollStartedAtRef.current = Date.now();
    const startedAt = pollStartedAtRef.current;
    const notifyTimeout = () => {
      if (pollTimeoutNotifiedRef.current) return;
      pollTimeoutNotifiedRef.current = true;
      toast.info("处理时间较长，请稍后刷新页面查看结果");
    };
    if (Date.now() - startedAt > 15 * 60_000) {
      notifyTimeout();
      return;
    }
    const timer = setInterval(() => {
      if (Date.now() - startedAt > 15 * 60_000) {
        clearInterval(timer);
        notifyTimeout();
        return;
      }
      loadSessions();
    }, 2000);
    return () => clearInterval(timer);
  }, [sessions, loadSessions]);

  // A2.3: 文档处理完成 → toast 提示
  const prevSessionsRef = useRef(sessions);
  useEffect(() => {
    const prev = prevSessionsRef.current;
    prevSessionsRef.current = sessions;
    for (const s of sessions) {
      const prevS = prev.find((p) => p.id === s.id);
      if (
        prevS &&
        prevS.docStatus &&
        prevS.docStatus !== "COMPLETED" &&
        s.docStatus === "COMPLETED"
      ) {
        toast.success("文档处理完成！", {
          description: `「${s.fileName ?? s.title}」已就绪`,
          action: {
            label: "生成笔记",
            onClick: () => {
              handleSelectSession(s.id);
              setCurrentStep(2);
            },
          },
          duration: 8000,
        });
        // D6: 记录首次成功时间
        track({ type: "processing_complete", durationMs: 0 });
      }
    }
  }, [sessions]); // eslint-disable-line

  // D6: 步骤浏览追踪
  useEffect(() => {
    if (currentStep >= 1 && currentStep <= 6) {
      track({ type: "step_view", step: currentStep });
    }
  }, [currentStep]);

  const step1Ready = !!activeSession && activeSession.docStatus === "COMPLETED";
  const step2Ready = !!note;

  useEffect(() => {
    const next = new Set(completedSteps);
    if (step1Ready) next.add(1);
    if (step2Ready) next.add(2);
    updateSessionCache({ completedSteps: next });
  }, [step1Ready, step2Ready]); // eslint-disable-line

  // 页面刷新后，根据已有内容自动恢复 completedSteps（2-6 步）
  const restoreKey = activeSession?.docId ?? null;
  useEffect(() => {
    if (!restoreKey || activeSession?.docStatus !== "COMPLETED") return;
    let cancelled = false;
    const restoreSessionId = activeSession?.id ?? null;
    (async () => {
      const api = await import("@/lib/api");
      const [studyNote, maps, cards, quizzes, flowNotes] = await Promise.all([
        api.getStudyNote(restoreKey).catch(() => null),
        api.listMindMaps(restoreKey).catch(() => []),
        api.listFlashcards(restoreKey).catch(() => []),
        api.listQuizzes(restoreKey).catch(() => []),
        api.listFlowNotes(restoreKey).catch(() => []),
      ]);
      if (cancelled) return;
      updateSessionCacheFor(restoreSessionId, (prev) => {
        const next = new Set(prev.completedSteps ?? EMPTY_STEPS);
        next.add(1);
        if (studyNote) next.add(2);
        if (maps.length > 0) next.add(3);
        if (cards.length > 0) next.add(4);
        if (quizzes.length > 0) next.add(5);
        if (flowNotes.length > 0) next.add(6);
        return { completedSteps: next, note: studyNote ?? prev.note };
      });
    })();
    return () => { cancelled = true; };
  }, [restoreKey, activeSession?.docStatus]); // eslint-disable-line

  // 全局键盘快捷键: 1-6 跳转步骤, Ctrl+/ 对话, Ctrl+Shift+D 暗黑模式, ? 快捷键帮助
  // step 4(卡片) 时禁用数字键 1-4（卡片自评用），5-6 仍可跳转
  const toggleChat = useCallback(() => setChatOpen((v) => !v), []);
  const togglePin = useCallback(() => {
    setTutorPinned((v) => {
      localStorage.setItem("tutor_docked", v ? "0" : "1");
      return !v;
    });
  }, []);
  // TutorWorkspace overlay 自带移动端底部抽屉形态 — 不再跳整页路由，保持学习上下文
  const openTutor = useCallback(() => {
    setChatOpen(true);
  }, []);
  const toggleShortcuts = useCallback(() => setShortcutsOpen((v) => !v), []);
  useGlobalKeyboard({
    onGoStep: goStep,
    onToggleChat: toggleChat,
    onToggleShortcuts: toggleShortcuts,
    totalSteps: STEPS.length,
    numberKeysHandledUpTo: currentStep === 4 ? 4 : 0,
  });

  const renderStep = () => {
    const docId = activeSession?.docId ?? null;
    const docStatus = activeSession?.docStatus ?? null;
    const docUuid = activeSession?.docUuid ?? null;
    const sessionId = activeSession?.id ?? null;

    switch (currentStep) {
      case 1:
        // 已选中文档且处理完成 → 显示大纲视图
        if (activeSession && activeSession.docStatus === "COMPLETED") {
          return (
            <div className="flex h-full flex-col">
              <div className="flex items-center justify-between px-1 pb-2 pt-0.5">
                <span className="text-xs text-muted-foreground">大纲就绪</span>
                <div className="flex items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => setLectureListOpen(true)}
                    className="inline-flex items-center gap-1 rounded-md border border-border/60 px-2 py-1 text-xs font-medium text-foreground/60 hover:bg-foreground/5 transition-colors shrink-0"
                    title="查看本讲义已生成的讲解文稿"
                  >
                    <FileText className="h-3.5 w-3.5 opacity-60" />
                    我的讲解文稿
                  </button>
                </div>
              </div>
              <div className="min-h-0 flex-1">
                <DocumentOutlineView
                  docId={docId}
                  docStatus={docStatus}
                  embedded
                  onContextChange={setChatContext}
                  onGenerate={handleOutlineGenerate}
                />
              </div>
            </div>
          );
        }
        // 已选中文档但处理中 → 显示处理进度卡片
        if (activeSession && activeSession.docStatus && activeSession.docStatus !== "FAILED") {
          return (
            <div className="flex-1 flex flex-col items-center justify-center gap-6 p-4 md:p-8">
              <ProcessingStatusCard
                fileName={activeSession.fileName ?? activeSession.title}
                status={activeSession.docStatus}
                chunkCount={activeSession.chunkCount}
              />
            </div>
          );
        }
        // 已选中文档但处理失败 → 显示错误提示 + 恢复路径（重试/删除）
        if (activeSession && activeSession.docStatus === "FAILED") {
          return (
            <div className="flex-1 flex flex-col items-center justify-center gap-4 p-4 md:p-8">
              <div className="text-center space-y-2 max-w-md">
                <div className="inline-flex h-16 w-16 items-center justify-center rounded-2xl bg-destructive/10 mb-2">
                  <X className="h-7 w-7 text-destructive" />
                </div>
                <h2 className="text-lg font-semibold text-foreground">文档处理失败</h2>
                <p className="text-sm text-muted-foreground">「{activeSession.fileName ?? activeSession.title}」处理时出错，可重新解析或删除后重新上传。</p>
              </div>
              <div className="flex flex-wrap items-center justify-center gap-2">
                <Button
                  size="sm"
                  className="rounded-xl gap-1.5"
                  onClick={() => handleRetryDocument(activeSession.id)}
                >
                  <RotateCw className="h-3.5 w-3.5" />
                  重新解析
                </Button>
                <Button
                  variant="outline"
                  size="sm"
                  className="rounded-xl gap-1.5 text-destructive hover:text-destructive hover:bg-destructive/10"
                  onClick={async () => {
                    const ok = await confirm({
                      title: `删除「${activeSession.fileName ?? activeSession.title}」？`,
                      description: "此操作将删除文档及所有关联的闪卡、测验、笔记等数据，不可恢复。",
                      confirmLabel: "删除",
                      destructive: true,
                    });
                    if (ok) handleDeleteDocument(activeSession.id);
                  }}
                >
                  <X className="h-3.5 w-3.5" />
                  删除文档
                </Button>
              </div>
            </div>
          );
        }
        // 未选中文档 → 显示上传+文档列表
        return (
          <div className="flex-1 flex flex-col items-center justify-center gap-4 md:gap-6 p-4 md:p-8">
            <div className="text-center space-y-2 max-w-md">
              <div className="inline-flex h-16 w-16 items-center justify-center rounded-2xl bg-primary/10 mb-2">
                <Upload className="h-7 w-7 text-primary" />
              </div>
              <h2 className="text-xl font-brand-heading text-foreground">上传一份讲义，开始像读书一样学习</h2>
              <p className="text-sm text-muted-foreground leading-relaxed">
                AI 会自动解析文档、生成笔记和闪卡，三分钟后你就能开始复习。
              </p>
            </div>

            <label
              className={cn(
                "flex flex-col items-center gap-2 md:gap-3 rounded-2xl border-2 border-dashed p-6 md:p-10 cursor-pointer transition-all",
                "border-muted-foreground/25 hover:border-primary/50 hover:bg-primary/5",
                "w-full max-w-lg",
                dragOver && "border-primary bg-primary/5 ring-2 ring-primary/20",
              )}
              onDragOver={(e) => e.preventDefault()}
              onDragEnter={() => setDragOver(true)}
              onDragLeave={() => setDragOver(false)}
              onDrop={(e) => {
                e.preventDefault();
                setDragOver(false);
                if (e.dataTransfer.files.length > 0) handleUpload(e.dataTransfer.files);
              }}
            >
              <Upload className="h-6 w-6 text-muted-foreground/50" />
              <span className="text-sm text-muted-foreground">
                拖拽文件到此处，或<span className="text-primary font-medium">点击选择</span>
              </span>
              <span className="text-xs text-muted-foreground/50">PDF · DOCX · PPTX · TXT · 图片 · Markdown · HTML · Excel · CSV</span>
              <input
                type="file"
                multiple
                accept=".pdf,.doc,.docx,.ppt,.pptx,.txt,.md,.html,.htm,.xlsx,.csv,.jpg,.jpeg,.png,.bmp,.tiff,image/*,application/pdf,text/plain,application/msword,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation,text/markdown,text/html,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv"
                onChange={(e) => {
                  const files = e.target.files;
                  if (files && files.length > 0) handleUpload(files);
                  e.target.value = "";
                }}
                className="hidden"
              />
            </label>

            {uploading && (
              <div className="w-full max-w-lg space-y-2">
                <div className="flex items-center justify-between text-sm">
                  <span className="flex items-center gap-2 text-muted-foreground">
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    {uploadProgress < 80 ? "正在上传文件..." : "上传完成，准备处理..."}
                  </span>
                  <span className="flex items-center gap-2 text-xs text-muted-foreground">
                    {uploadProgress}%
                    <button
                      type="button"
                      onClick={cancelUpload}
                      className="rounded-md px-2 py-1 text-xs text-muted-foreground hover:text-destructive hover:bg-destructive/10 transition-colors"
                      title="取消上传"
                    >
                      取消
                    </button>
                  </span>
                </div>
                <div className="relative h-2 w-full overflow-hidden rounded-full bg-muted/50" role="progressbar" aria-valuenow={uploadProgress} aria-valuemin={0} aria-valuemax={100} aria-label="文件上传进度">
                  <div
                    className="absolute inset-y-0 left-0 rounded-full bg-gradient-to-r from-primary/70 to-primary transition-all duration-500 ease-out"
                    style={{ width: `${uploadProgress}%` }}
                  />
                  {uploadProgress < 100 && (
                    <div className="absolute inset-y-0 left-0 rounded-full bg-gradient-to-r from-transparent via-white/20 to-transparent animate-[shimmer_1.5s_ease-in-out_infinite]" style={{ width: `${uploadProgress}%` }} />
                  )}
                </div>
              </div>
            )}

            {!uploading && sessions.length > 0 && (
              <div className="w-full max-w-lg space-y-2">
                <div className="flex items-center gap-2">
                  <p className="text-xs text-muted-foreground/60 font-medium px-1">已上传文档</p>
                  {sessions.length > 3 && (
                    <div className="relative flex-1">
                      <Search className="absolute left-2 top-1/2 -translate-y-1/2 h-3 w-3 text-muted-foreground/30" />
                      <input
                        type="text"
                        value={docSearch}
                        onChange={(e) => setDocSearch(e.target.value)}
                        placeholder="搜索..."
                        className="w-full rounded-md border border-border/50 bg-muted/20 pl-6 pr-2 py-1 text-[11px] outline-none focus:border-primary/30"
                      />
                    </div>
                  )}
                </div>
                {sessions
                  .filter((s) => !docSearch || (s.fileName ?? s.title).toLowerCase().includes(docSearch.toLowerCase()))
                  .map((s) => (
                  <div
                    key={s.id}
                    role="button"
                    tabIndex={0}
                    aria-label={`选择文档：${s.fileName ?? s.title}`}
                    onClick={() => handleSelectSession(s.id)}
                    onKeyDown={(e) => {
                      if (e.key === "Enter" || e.key === " ") {
                        e.preventDefault();
                        handleSelectSession(s.id);
                      }
                    }}
                    className={cn(
                      "group flex items-center gap-2 rounded-lg px-3 py-2 text-sm cursor-pointer transition-all",
                      activeSession?.id === s.id
                        ? "bg-primary/10 ring-1 ring-primary/30 text-foreground font-medium"
                        : "hover:bg-muted text-muted-foreground",
                    )}
                  >
                    <FileText className="h-3.5 w-3.5 shrink-0" />
                    <span className="flex-1 truncate">{s.fileName ?? s.title}</span>
                    {s.docStatus && s.docStatus !== "COMPLETED" && s.docStatus !== "FAILED" && (
                      <span className="text-[11px] text-muted-foreground/60 shrink-0">
                        {s.docStatus === "UPLOADING" ? "上传中" : s.chunkCount ? `${s.chunkCount}片` : "处理中"}
                      </span>
                    )}
                    <button
                      type="button"
                      onClick={async (e) => {
                        e.stopPropagation();
                        const ok = await confirm({
                          title: `删除「${s.fileName ?? s.title}」？`,
                          description: "此操作将删除文档及所有关联的闪卡、测验、笔记等数据，不可恢复。",
                          confirmLabel: "删除",
                          destructive: true,
                        });
                        if (ok) handleDeleteDocument(s.id);
                      }}
                      className="opacity-0 max-md:opacity-100 group-hover:opacity-100 p-0.5 max-md:p-1.5 max-md:min-w-[44px] max-md:min-h-[44px] rounded active:bg-destructive/10 hover:bg-destructive/10 text-muted-foreground hover:text-destructive transition-all shrink-0"
                      title="删除文档"
                    >
                      <X className="h-3 w-3" />
                    </button>
                    <span
                      className={cn(
                        "inline-block h-1.5 w-1.5 rounded-full shrink-0",
                        s.docStatus === "COMPLETED"
                          ? "bg-lime-500"
                          : s.docStatus === "FAILED"
                            ? "bg-destructive"
                            : s.docStatus === "PROCESSING"
                              ? "bg-blue-400 animate-pulse"
                              : "bg-blue-400 animate-pulse",
                      )}
                    />
                  </div>
                ))}
              </div>
            )}
          </div>
        );

      case 2:
        return (
          <StudyNoteView
            docId={docId}
            docStatus={docStatus}
            embedded
            onContextChange={setChatContext}
            sectionContext={activeCache?.sectionContext}
            startChunk={activeCache?.startChunk}
            endChunk={activeCache?.endChunk}
            studyMode={activeDocMode.studyMode}
            examTrack={activeDocMode.examTrack ?? undefined}
            generateTrigger={activeCache?.outlineGenerateTrigger}
            onTriggerConsumed={consumeOutlineTrigger}
            generating={activeCache?.noteGenerating}
            onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { noteGenerating: v })}
            onGenerated={() => {
              import("@/lib/api").then(({ getStudyNote }) => {
                if (docId) getStudyNote(docId).then((n) => updateSessionCacheFor(sessionId, { note: n }));
              });
              updateSessionCacheFor(sessionId, (prev) => ({ completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 2]) }));
            }}
          />
        );

      case 3:
        return (
          <MindMapView
            docId={docId}
            docStatus={docStatus}
            embedded
            onContextChange={setChatContext}
            sectionContext={activeCache?.sectionContext}
            startChunk={activeCache?.startChunk}
            endChunk={activeCache?.endChunk}
            studyMode={activeDocMode.studyMode}
            examTrack={activeDocMode.examTrack ?? undefined}
            generateTrigger={activeCache?.outlineGenerateTrigger}
            onTriggerConsumed={consumeOutlineTrigger}
            generating={activeCache?.mindMapGenerating}
            onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { mindMapGenerating: v })}
            onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({ completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 3]) }))}
          />
        );

      case 4:
        return (
          <FlashcardView
            docId={docId}
            docUuid={docUuid}
            sessionId={sessionId}
            embedded
            onContextChange={setChatContext}
            sectionContext={activeCache?.sectionContext}
            startChunk={activeCache?.startChunk}
            endChunk={activeCache?.endChunk}
            generateTrigger={activeCache?.outlineGenerateTrigger}
            onTriggerConsumed={consumeOutlineTrigger}
            generating={activeCache?.flashcardGenerating}
            onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { flashcardGenerating: v })}
            onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({ completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 4]) }))}
          />
        );

      case 5:
        return (
          <QuizView
            docId={docId}
            docUuid={docUuid}
            sessionId={sessionId}
            embedded
            onContextChange={setChatContext}
            sectionContext={activeCache?.sectionContext}
            startChunk={activeCache?.startChunk}
            endChunk={activeCache?.endChunk}
            generateTrigger={activeCache?.outlineGenerateTrigger}
            onTriggerConsumed={consumeOutlineTrigger}
            generating={activeCache?.quizGenerating}
            onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { quizGenerating: v })}
            onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({ completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 5]) }))}
          />
        );

      case 6:
        return (
          <FlowNoteView
            docId={docId}
            docStatus={docStatus}
            sessionId={sessionId}
            docUuid={docUuid}
            embedded
            onContextChange={setChatContext}
            onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({ completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 6]) }))}
          />
        );

      default:
        return null;
    }
  };

  if (auth.loading || !auth.token) {
    return (
      <div className="flex h-full items-center justify-center">
        {auth.loading && <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />}
      </div>
    );
  }

  return (
    <>
      {/* Skip to content — keyboard-only */}
      <a href="#main-content" className="skip-to-content">跳转到主内容</a>
      <AppShell
        sidebar={
          <AppSidebar
            documents={sidebarDocs}
            folders={folders}
            activeSessionId={activeSession?.id ?? null}
            onSelectSession={handleSelectSession}
            onUpload={handleUpload}
            onDeleteDocument={handleDeleteDocument}
            onRetryDocument={handleRetryDocument}
            onRenameDocument={handleRenameDocument}
            onCreateFolder={handleCreateFolder}
            onDeleteFolder={handleDeleteFolder}
            onRenameFolder={handleRenameFolder}
            onUpdateFolderColor={handleUpdateFolderColor}
            onMoveDocument={handleMoveDocument}
            onReorderFolders={handleReorderFolders}
            onArchiveDocument={handleArchiveDocument}
            onStudyModeChange={handleStudyModeChange}
            onExamTrackChange={handleExamTrackChange}
            loading={sessionsLoading}
          />
        }
      >
      <main id="main-content" tabIndex={-1} role="main" className="flex-1 flex flex-col min-w-0 h-full outline-none">
        <header className="relative z-30 flex items-center justify-between px-3 md:px-4 py-2 border-b border-border/50 bg-background/50 backdrop-blur shrink-0">
          <div className="flex items-center gap-2 md:gap-3">
            <button
              type="button"
              className="md:hidden h-8 w-8 inline-flex items-center justify-center rounded-lg hover:bg-muted transition-colors"
              onClick={toggleCollapsed}
              title="菜单"
              aria-label={collapsed ? "打开侧边栏菜单" : "关闭侧边栏菜单"}
            >
              {collapsed ? <Menu className="h-4 w-4" /> : <PanelLeftClose className="h-4 w-4" />}
            </button>
            {/* 品牌标（移动端专用：桌面端由侧栏 Logo 承担，避免重复） */}
            <div className="hidden sm:block md:hidden">
              <BrandMark variant="header" />
            </div>
            <div>
              {activeSession ? (
                <p className="text-xs font-brand-heading text-muted-foreground truncate max-w-[140px] md:max-w-[240px]">
                  {activeSession.fileName ?? activeSession.title}
                </p>
              ) : (
                <p className="text-[11px] font-medium text-muted-foreground/60 hidden sm:block">
                  学习工作区
                </p>
              )}
            </div>
            {activeSession && (
              <ExamModeToggle
                studyMode={activeDocMode.studyMode}
                examTrack={activeDocMode.examTrack}
                onModeChange={(mode) => handleStudyModeChange(activeSession.id, mode)}
                onTrackChange={(track) => handleExamTrackChange(activeSession.id, track)}
              />
            )}
          </div>
          <div className="flex items-center gap-1">
            <NotificationBell />
            <Button
              variant="ghost"
              size="icon"
              className="h-8 w-8 rounded-lg"
              onClick={openTutor}
              title="AI 对话助手"
              aria-label="AI 对话助手"
            >
              <MessageSquare className="h-4 w-4" />
            </Button>
            <Button
              variant="ghost"
              size="icon"
              className="h-8 w-8 rounded-lg"
              onClick={() => setModelSettingsOpen(true)}
              title="AI 模型设置"
              aria-label="AI 模型设置"
            >
              <SlidersHorizontal className="h-4 w-4" />
            </Button>
            <ThemeToggle />

            {/* User menu → 学习概况 */}
            <button
              type="button"
              onClick={openDashboard}
              className="flex items-center gap-1.5 rounded-lg px-2 py-1 text-[11px] text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
              title="学习概况"
              aria-label="学习概况"
            >
              <User className="h-3.5 w-3.5" />
              <span className="hidden sm:inline max-w-[120px] truncate">
                {auth.user?.displayName ?? auth.user?.username ?? "用户"}
              </span>
            </button>
          </div>
        </header>

        {sessionsError && (
          <div role="alert" className="flex shrink-0 items-center gap-2 border-b border-destructive/20 bg-destructive/5 px-3 py-2 text-xs text-destructive md:px-4">
            <AlertTriangle className="h-3.5 w-3.5 shrink-0" />
            <span className="flex-1">会话列表加载失败，可能是网络波动。</span>
            <button
              type="button"
              onClick={() => void loadSessions()}
              className="rounded-md px-2 py-1 font-medium text-primary transition-colors hover:bg-primary/10"
            >
              重试
            </button>
          </div>
        )}

        {!showKnowledgeGraph && (
          <LearningPath
            steps={STEPS}
            currentStep={currentStep}
            completedSteps={completedSteps}
            generatingSteps={generatingSteps}
            onStepClick={goStep}
          />
        )}

        <div className="flex-1 flex flex-col min-h-0 overflow-hidden relative">
          {/* Contextual step hint — shown on first visit to each step */}
          {!showKnowledgeGraph && (
            <StepHint
              step={currentStep}
              visible={stepHintVisible}
              onDismiss={dismissHint}
            />
          )}
          <ErrorBoundary>
          {/* 到期闪卡提醒条 — 极简，仅在有闪卡到期时出现 */}
          {!showKnowledgeGraph && (
            <TodayActionCard
              hasSessions={sessions.length > 0}
              onAction={(action) => {
                const s = sessions.find((x) => x.docId === action.docId);
                if (s) setActiveSession(s);
                setCurrentStep(4);
              }}
            />
          )}
          {/* 文档就绪 → 快捷入口（极简细条） */}
          {!showKnowledgeGraph && activeSession?.docStatus === "COMPLETED" && !note && currentStep === 1 && (
            <div className="shrink-0 px-3 md:px-4 pt-2">
              <div className="flex items-center gap-2.5 rounded-lg border border-primary/10 bg-primary/5 px-3 py-1.5 animate-in fade-in slide-in-from-top-2 duration-300">
                <NotebookText className="h-3.5 w-3.5 text-primary/60 shrink-0" />
                <p className="text-xs text-foreground/80 flex-1 min-w-0 truncate">
                  <span className="text-muted-foreground">AI 已解析完</span>
                  <span className="font-medium text-foreground/90">「{activeSession.fileName ?? activeSession.title}」</span>
                </p>
                <button
                  type="button"
                  onClick={() => setCurrentStep(2)}
                  className="inline-flex items-center gap-0.5 rounded-md px-2 py-1 text-xs font-medium text-primary hover:bg-primary/10 transition-colors shrink-0"
                >
                  生成笔记
                  <ChevronRight className="h-3 w-3 opacity-60" />
                </button>
              </div>
            </div>
          )}
          {showKnowledgeGraph ? (
            <KnowledgeGraphPage
              sessions={sessions}
              onSelectSession={(sessionId) => {
                handleSelectSession(sessionId);
                setShowKnowledgeGraph(false);
              }}
              onOpenChat={(contextHint) => {
                setChatContext(contextHint);
                setChatOpen(true);
              }}
            />
          ) : (
            /* keyed fade：步骤切换 150ms 淡入，替代整块内容瞬跳 */
            <div key={currentStep} className="flex min-h-0 flex-1 flex-col animate-in fade-in duration-150">
              {renderStep()}
            </div>
          )}

          {/* 讲解文稿: 生成向导 + 课堂播放器 */}
          {lecturePanelOpen && activeSession && (
            <LectureGenerateModal
              docId={activeSession.docId}
              title={activeSession.fileName ?? activeSession.title}
              sectionContext={activeCache?.sectionContext}
              startChunk={activeCache?.startChunk}
              endChunk={activeCache?.endChunk}
              sectionIds={activeCache?.lectureSectionIds}
              initialTone={activeDocMode.studyMode === "EXAM" ? "EXAM" : "UNDERSTAND"}
              examTrack={activeDocMode.examTrack ?? undefined}
              onClose={() => setLecturePanelOpen(false)}
              onOpen={(lectureId) => {
                setLecturePanelOpen(false);
                setLectureViewId(lectureId);
              }}
            />
          )}
          {lectureViewId && (
            <LectureViewModal
              lectureId={lectureViewId}
              title="讲解文稿"
              onClose={() => setLectureViewId(null)}
            />
          )}
          {lectureListOpen && activeSession && (
            <LectureListModal
              docId={activeSession.docId}
              onClose={() => setLectureListOpen(false)}
              onOpen={(lectureId) => {
                setLectureListOpen(false);
                setLectureViewId(lectureId);
              }}
            />
          )}
          </ErrorBoundary>
          {/* Floating Ask AI button — visible in steps 2-6 */}
          {!showKnowledgeGraph && currentStep >= 2 && (
            <button
              type="button"
              aria-label="打开 AI 对话"
              onClick={openTutor}
              className="absolute bottom-4 right-4 z-20 flex items-center gap-2 px-4 py-2.5 rounded-full bg-primary text-primary-foreground shadow-md hover:shadow-lg active:scale-[0.98] transition-all text-sm font-medium"
            >
              <MessageSquare className="h-4 w-4" />
              <span className="hidden sm:inline">Ask AI</span>
            </button>
          )}
        </div>

        {!showKnowledgeGraph && (
          <div className="flex items-center justify-between px-3 md:px-6 py-2.5 md:py-3 border-t border-border/50 bg-background/50 shrink-0">
            <Button
              variant="ghost"
              size="sm"
              className="gap-1 md:gap-1.5 rounded-xl text-sm h-9"
              onClick={goPrev}
              disabled={currentStep <= 1}
            >
              <ChevronLeft className="h-4 w-4" />
              <span className="hidden sm:inline">上一步</span>
            </Button>

            <span className="text-xs text-muted-foreground/60 tabular-nums">
              {currentStep} / {STEPS.length}
            </span>

            <Button
              variant="ghost"
              size="sm"
              className="gap-1 md:gap-1.5 rounded-xl text-sm h-9"
              onClick={goNext}
              disabled={currentStep >= STEPS.length}
            >
              <span className="hidden sm:inline">下一步</span>
              <ChevronRight className="h-4 w-4" />
            </Button>
          </div>
        )}
      </main>

      {/* Tutor Workspace — Docked (inline panel) or Overlay (floating) */}
      {chatOpen && tutorMode === "docked" && (
        <TutorWorkspace
          mode="docked"
          open={chatOpen}
          onClose={() => setChatOpen(false)}
          onTogglePin={togglePin}
          pinned={tutorPinned}
          docUuid={activeSession?.docUuid ?? null}
          docId={activeSession?.docId ?? null}
          activityType={STEP_ACTIVITY_MAP[currentStep] ?? null}
          contextHint={chatContext || null}
          docName={activeSession ? (activeSession.fileName ?? activeSession.title) : null}
        />
      )}
      <TutorWorkspace
        mode="overlay"
        open={chatOpen && tutorMode === "overlay"}
        onClose={() => setChatOpen(false)}
        onTogglePin={togglePin}
        pinned={tutorPinned}
        docUuid={activeSession?.docUuid ?? null}
        docId={activeSession?.docId ?? null}
        activityType={STEP_ACTIVITY_MAP[currentStep] ?? null}
        contextHint={chatContext || null}
        docName={activeSession ? (activeSession.fileName ?? activeSession.title) : null}
      />

      {/* 个人中心面板 — 桌面端侧边面板（移动端通过 /dashboard 全屏页面） */}
      {userMenuOpen && (
        <>
          <div className="hidden md:block fixed inset-0 z-40 bg-black/30" onClick={() => setUserMenuOpen(false)} />
          <div ref={userMenuRef} role="dialog" aria-modal="true" aria-label="学习概况" className="hidden md:flex fixed right-0 top-0 bottom-0 z-50 w-[340px] max-w-[85vw] bg-card border-l border-border shadow-lg flex-col animate-in slide-in-from-right duration-200">
            {/* 用户信息 */}
            <div className="flex items-center justify-between px-4 py-3 border-b border-border/50">
              <div className="flex items-center gap-2.5 min-w-0">
                <div className="h-9 w-9 rounded-full bg-primary/10 flex items-center justify-center text-sm font-semibold text-primary shrink-0">
                  {(auth.user?.displayName ?? auth.user?.username ?? "U")[0]}
                </div>
                <div className="min-w-0">
                  <p className="text-sm font-medium text-foreground truncate">
                    {auth.user?.displayName ?? auth.user?.username}
                  </p>
                  <p className="text-[11px] text-muted-foreground truncate">
                    {auth.user?.email}
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setUserMenuOpen(false)}
                className="h-7 w-7 flex items-center justify-center rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            {/* 个人看板 */}
            <div className="flex-1 overflow-y-auto">
              <StatsDashboard onAction={(action) => {
                setUserMenuOpen(false);
                if (action === "upload") {
                  fileInputRef.current?.click();
                } else if (action === "flashcard") {
                  setCurrentStep(4);
                } else if (action === "quiz") {
                  setCurrentStep(5);
                } else if (action === "knowledge-graph") {
                  setShowKnowledgeGraph(true);
                } else if (typeof action === "object" && action.type === "flashcard-doc") {
                  const s = sessions.find((x) => x.docId === action.docId);
                  if (s) { setActiveSession(s); }
                  setCurrentStep(4);
                }
              }} />
            </div>

            {/* 退出登录 */}
            <div className="border-t border-border/50 p-3">
              <button
                type="button"
                role="menuitem"
                onClick={async () => {
                  const ok = await confirm({ title: "退出登录？", description: "学习进度已自动保存，重新登录后可继续。", confirmLabel: "退出" });
                  if (ok) { auth.logout(); setUserMenuOpen(false); }
                }}
                className="flex w-full items-center justify-center gap-2 rounded-lg px-3 py-2 text-sm text-muted-foreground hover:text-destructive hover:bg-destructive/10 transition-all"
              >
                <LogOut className="h-4 w-4" />
                退出登录
              </button>
            </div>
          </div>
        </>
      )}

      {/* 隐藏文件输入 — 供看板快捷入口触发 */}
      <input
        ref={fileInputRef}
        type="file"
        multiple
        accept=".pdf,.doc,.docx,.ppt,.pptx,.txt,.md,.html,.htm,.xlsx,.csv,.jpg,.jpeg,.png,.bmp,.tiff,image/*,application/pdf,text/plain,application/msword,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation,text/markdown,text/html,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv"
        onChange={(e) => {
          const files = e.target.files;
          if (files && files.length > 0) handleUpload(files);
          e.target.value = "";
        }}
        className="hidden"
      />

      {/* Onboarding tour — first-time user guide */}
      <OnboardingTour open={tourOpen} onClose={() => setTourOpen(false)} userId={auth.user?.id} />

      {/* Keyboard shortcuts help overlay */}
      <ShortcutsHelp open={shortcutsOpen} onOpenChange={setShortcutsOpen} />
      <ModelSettingsDialog open={modelSettingsOpen} onOpenChange={setModelSettingsOpen} />
      {confirmDialog}

      {/* Folder suggestion toast after upload */}
      {folderSuggestion && folders.length > 0 && (() => {
        const fileNameLower = folderSuggestion.fileName.toLowerCase();
        const suggestedFolder = folders.find((f) =>
          fileNameLower.includes(f.name.toLowerCase()),
        );
        return (
          <div className="fixed bottom-4 left-1/2 -translate-x-1/2 z-[70] w-[calc(100%-2rem)] max-w-md animate-in slide-in-from-bottom-4 duration-300">
            <div className="rounded-xl border border-border bg-card shadow-md p-3 space-y-2.5">
              <div className="flex items-center justify-between">
                <p className="text-sm font-medium text-foreground">
                  上传成功！要归入文件夹吗？
                </p>
                <button
                  type="button"
                  onClick={dismissFolderSuggestion}
                  className="h-6 w-6 flex items-center justify-center rounded-md text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              </div>
              <div className="flex flex-wrap gap-1.5">
                {folders.map((f) => {
                  const isSuggested = suggestedFolder?.id === f.id;
                  return (
                    <button
                      key={f.id}
                      type="button"
                      onClick={() => handleSuggestionMove(f.id)}
                      className={cn(
                        "relative flex items-center gap-1.5 rounded-lg px-3 py-2.5 min-h-[44px] text-sm transition-all",
                        isSuggested
                          ? "bg-primary/15 text-primary font-medium ring-1 ring-primary/30"
                          : "bg-muted/50 text-muted-foreground hover:bg-muted hover:text-foreground",
                      )}
                    >
                      <Folder className="h-3.5 w-3.5 shrink-0" style={{ color: f.color }} />
                      <span className="truncate">{f.name}</span>
                      {isSuggested && (
                        <span className="text-[11px] bg-primary/20 text-primary rounded px-1 py-0.5 font-medium">
                          推荐
                        </span>
                      )}
                    </button>
                  );
                })}
                <button
                  type="button"
                  onClick={() => handleSuggestionMove(null)}
                  className="flex items-center gap-1.5 rounded-lg px-3 py-2.5 min-h-[44px] text-sm text-muted-foreground hover:bg-muted hover:text-foreground transition-all"
                >
                  不归类
                </button>
              </div>
            </div>
          </div>
        );
      })()}
      </AppShell>
    </>
  );
}
