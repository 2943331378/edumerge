"use client";

import { useEffect, useState, useCallback, useRef, useMemo } from "react";
import dynamic from "next/dynamic";
import { useMediaQuery } from "@/hooks/useMediaQuery";
import { AppSidebar, type UploadedDoc, type FolderInfo } from "@/components/app-sidebar";
import { AppShell } from "@/components/shell/AppShell";
import { useShell } from "@/components/shell/shell-context";
import { listFolders, createFolder, deleteFolder, updateFolder, moveDocumentToFolder, updateStudyProfile, getStudyProfile } from "@/lib/api";
import { LearningPath, type StepDef } from "@/components/learning-path";
import { ErrorBoundary } from "@/components/ErrorBoundary";
import { TodayActionCard } from "@/components/TodayActionCard";
import { ShortcutsHelp } from "@/components/ShortcutsHelp";
import { OnboardingTour, isOnboardingDone } from "@/components/OnboardingTour";
import { StepHint, isStepHintDismissed, dismissStepHint } from "@/components/StepHint";
import { WorkspaceStepContent } from "@/components/workspace/WorkspaceStepContent";
import { WorkspaceDocumentView } from "@/components/workspace/WorkspaceDocumentView";
import { HomeHeader } from "@/components/workspace/HomeHeader";
import { HomeUserMenu } from "@/components/workspace/HomeUserMenu";
import { FolderSuggestionToast } from "@/components/workspace/FolderSuggestionToast";
import { WorkspaceStepFooter } from "@/components/workspace/WorkspaceStepFooter";
import { TutorPanels } from "@/components/workspace/TutorPanels";
import { WorkspaceLectureModals } from "@/components/workspace/WorkspaceLectureModals";
import { WorkspaceSlideModals, type SlideGenParams } from "@/components/workspace/WorkspaceSlideModals";
import { getSlidesFeature } from "@/lib/slideGenerate";
import { ReadyNoteBanner } from "@/components/workspace/ReadyNoteBanner";
import { SessionsErrorBanner } from "@/components/workspace/SessionsErrorBanner";
import { useAuth } from "@/lib/auth-context";
import { cleanStaleEntries } from "@/lib/progressStorage";
import { useGlobalKeyboard } from "@/hooks/useGlobalKeyboard";
import { useSessionState } from "@/hooks/useSessionState";
import { useStepNavigation } from "@/hooks/useStepNavigation";
import { useUploadState, type UploadCompleteInfo } from "@/hooks/useUploadState";
import { useDocumentCompletionToast, useRestoreCompletedSteps } from "@/hooks/useWorkspaceEffects";
import { track } from "@/lib/analytics";
import { toast } from "sonner";
import {
  Upload, NotebookText, GitFork, Layers, HelpCircle,
  MessageSquare,
  Loader2, BookOpen,
} from "lucide-react";

/** 步骤视图懒加载占位 — 只在实际进入该步骤时下载对应 chunk */
function LazyViewFallback() {
  return (
    <div className="flex flex-1 items-center justify-center py-10">
      <Loader2 className="h-5 w-5 animate-spin text-muted-foreground/50" />
    </div>
  );
}

// 重型视图/弹窗按需加载，避免首屏把 Mermaid、KaTeX、Markdown、模考全部打进主包
const KnowledgeGraphPage = dynamic(() => import("@/components/KnowledgeGraphPage").then((m) => m.KnowledgeGraphPage), { ssr: false, loading: LazyViewFallback });
const ModelSettingsDialog = dynamic(() => import("@/components/ModelSettingsDialog").then((m) => m.ModelSettingsDialog), { ssr: false, loading: () => null });

const STEPS: StepDef[] = [
  { id: 1, label: "文档大纲", icon: Upload },
  { id: 2, label: "生成笔记", icon: NotebookText },
  { id: 3, label: "查看导图", icon: GitFork },
  { id: 4, label: "练卡片",   icon: Layers },
  { id: 5, label: "做测验",   icon: HelpCircle },
  { id: 6, label: "学习日志", icon: BookOpen },
];


const EMPTY_STEPS = new Set<number>();

/** 大纲生成类型 → 目标步骤映射 */
const OUTLINE_STEP_MAP: Record<string, number> = {
  note: 2,
  mindmap: 3,
  flashcard: 4,
  quiz: 5,
};

export default function HomePage() {
  const auth = useAuth();

  const { currentStep, setCurrentStep, goStep, goNext, goPrev } = useStepNavigation();

  const {
    sessions, activeSession, setActiveSession, sessionCache, loadSessions, updateSessionCache, updateSessionCacheFor,
    handleSelectSession, handleDeleteDocument, handleRetryDocument, handleRenameDocument,
    sessionsLoading,
    sessionsError,
  } = useSessionState(() => setCurrentStep(1), !auth.loading && !!auth.token);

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
  const [slideListOpen, setSlideListOpen] = useState(false);
  const [slidesEnabled, setSlidesEnabled] = useState(false);
  const [slideGenerateOpen, setSlideGenerateOpen] = useState(false);
  const [slideViewId, setSlideViewId] = useState<number | null>(null);
  const [slideGenParams, setSlideGenParams] = useState<SlideGenParams | undefined>(undefined);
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

  // ===== 演示文稿功能开关（后端 app.slides.enabled） =====
  useEffect(() => {
    getSlidesFeature()
      .then((f) => setSlidesEnabled(f.enabled))
      .catch(() => setSlidesEnabled(false));
  }, []);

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
    // 自动切到新上传文档：否则选定停留旧文档，后续批量操作（全选→生成）会误作用旧文档（审计 F2-008）。
    // 但旧文档有生成任务进行中时不抢占（延续 useUploadState 的「不打断当前任务」原则），改为 toast 提示。
    void loadSessions().then((list) => {
      const s = list.find((x) => x.id === info.sessionId);
      if (!s) return;
      const c = activeSession ? sessionCache.get(activeSession.id) : undefined;
      const busy = !!(c?.noteGenerating || c?.mindMapGenerating || c?.flashcardGenerating || c?.quizGenerating);
      if (busy) {
        toast.info(`「${s.fileName ?? s.title}」已上传，处理中 — 当前生成完成后可在侧栏切换`);
        return;
      }
      setActiveSession(s);
    });
    // Only show suggestion if there are existing folders
    if (folders.length === 0) return;
    // Clear any existing timer
    if (folderSuggestionTimer.current) clearTimeout(folderSuggestionTimer.current);
    setFolderSuggestion({ fileName: info.fileName, sessionId: info.sessionId });
    folderSuggestionTimer.current = setTimeout(() => {
      setFolderSuggestion(null);
      folderSuggestionTimer.current = null;
    }, 10000);
  }, [folders, loadSessions, setActiveSession, activeSession, sessionCache]);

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
    type: "note" | "mindmap" | "flashcard" | "quiz" | "lecture" | "slides",
    sectionContext: string,
    startChunk?: number,
    endChunk?: number,
    sectionIds?: string[],
  ) => {
    if (type === "slides") {
      setSlideGenParams({ sectionContext, startChunk, endChunk });
      setSlideGenerateOpen(true);
      return;
    }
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
      if (s) {
        setActiveSession(s);
        if (params.get("errorBook") === "1") {
          try { sessionStorage.setItem("edumerge_open_error_book", String(s.docId)); } catch { /* storage 不可用时仍进入测验 */ }
        }
      }
    }
    if (stepParam >= 1 && stepParam <= STEPS.length) setCurrentStep(stepParam);
  }, [sessions, setActiveSession, setCurrentStep]);

  useDocumentCompletionToast(sessions, (session) => {
    handleSelectSession(session.id);
    setCurrentStep(2);
  });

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

  useRestoreCompletedSteps(activeSession, updateSessionCacheFor);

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
    switch (currentStep) {
      case 1:
        return (
          <WorkspaceDocumentView
            activeSession={activeSession}
            sessions={sessions}
            uploading={uploading}
            uploadProgress={uploadProgress}
            dragOver={dragOver}
            docSearch={docSearch}
            onDragOverChange={setDragOver}
            onUpload={handleUpload}
            onCancelUpload={cancelUpload}
            onSearchChange={setDocSearch}
            onSelectSession={handleSelectSession}
            onDeleteSession={handleDeleteDocument}
            onRetrySession={handleRetryDocument}
            onOpenLectureList={() => setLectureListOpen(true)}
            onOpenSlideList={() => setSlideListOpen(true)}
            slidesEnabled={slidesEnabled}
            onContextChange={setChatContext}
            onOutlineGenerate={handleOutlineGenerate}
          />
        );

      default:
        return (
          <WorkspaceStepContent
            currentStep={currentStep}
            session={activeSession}
            cache={activeCache}
            studyMode={activeDocMode.studyMode}
            examTrack={activeDocMode.examTrack}
            onContextChange={setChatContext}
            onTriggerConsumed={consumeOutlineTrigger}
            updateSessionCacheFor={updateSessionCacheFor}
          />
        );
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
        <HomeHeader
          activeSession={activeSession}
          studyMode={activeDocMode.studyMode}
          examTrack={activeDocMode.examTrack}
          collapsed={collapsed}
          displayName={auth.user?.displayName ?? auth.user?.username ?? "用户"}
          onToggleCollapsed={toggleCollapsed}
          onStudyModeChange={(mode) => {
            if (activeSession) void handleStudyModeChange(activeSession.id, mode);
          }}
          onExamTrackChange={(track) => {
            if (activeSession) void handleExamTrackChange(activeSession.id, track);
          }}
          onOpenTutor={openTutor}
          onOpenModelSettings={() => setModelSettingsOpen(true)}
          onOpenDashboard={openDashboard}
        />

        {sessionsError && <SessionsErrorBanner onRetry={() => void loadSessions()} />}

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
          {!showKnowledgeGraph && activeSession?.docStatus === "COMPLETED" && !note && currentStep === 1 && (
            <ReadyNoteBanner
              fileName={activeSession.fileName ?? activeSession.title}
              onGenerateNote={() => setCurrentStep(2)}
            />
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

          <WorkspaceLectureModals
            session={activeSession}
            cache={activeCache}
            studyMode={activeDocMode.studyMode}
            examTrack={activeDocMode.examTrack}
            panelOpen={lecturePanelOpen}
            viewId={lectureViewId}
            listOpen={lectureListOpen}
            onClosePanel={() => setLecturePanelOpen(false)}
            onOpenView={(lectureId) => {
              setLecturePanelOpen(false);
              setLectureViewId(lectureId);
            }}
            onCloseView={() => setLectureViewId(null)}
            onCloseList={() => setLectureListOpen(false)}
            onOpenFromList={(lectureId) => {
              setLectureListOpen(false);
              setLectureViewId(lectureId);
            }}
          />
          <WorkspaceSlideModals
            docId={activeSession?.docId ?? null}
            docTitle={activeSession?.title ?? ""}
            generateOpen={slideGenerateOpen}
            genParams={slideGenParams}
            listOpen={slideListOpen}
            viewId={slideViewId}
            onCloseGenerate={() => setSlideGenerateOpen(false)}
            onCloseList={() => setSlideListOpen(false)}
            onCloseView={() => setSlideViewId(null)}
            onOpenView={(slideId) => setSlideViewId(slideId)}
          />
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
          <WorkspaceStepFooter
            currentStep={currentStep}
            totalSteps={STEPS.length}
            onPrev={goPrev}
            onNext={goNext}
          />
        )}
      </main>

      <TutorPanels
        chatOpen={chatOpen}
        mode={tutorMode}
        pinned={tutorPinned}
        session={activeSession}
        currentStep={currentStep}
        contextHint={chatContext}
        onClose={() => setChatOpen(false)}
        onTogglePin={togglePin}
      />

      <HomeUserMenu
        open={userMenuOpen}
        user={auth.user}
        onClose={() => setUserMenuOpen(false)}
        onAction={(action) => {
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
            if (s) setActiveSession(s);
            setCurrentStep(4);
          }
        }}
        onLogout={() => {
          auth.logout();
          setUserMenuOpen(false);
        }}
      />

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

      {folderSuggestion && folders.length > 0 && (
        <FolderSuggestionToast
          fileName={folderSuggestion.fileName}
          folders={folders}
          onMove={handleSuggestionMove}
          onDismiss={dismissFolderSuggestion}
        />
      )}
      </AppShell>
    </>
  );
}
