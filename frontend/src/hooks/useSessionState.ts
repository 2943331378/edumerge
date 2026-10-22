import { useState, useCallback, useEffect, useRef } from "react";
import { useQuery } from "@tanstack/react-query";
import { toast } from "sonner";
import type { SessionRecord, MindMapRecord, StudyNoteRecord } from "@/lib/api";
import { listSessions, deleteDocument, retryDocument, renameDocument } from "@/lib/api";
import { queryKeys } from "@/lib/queryKeys";

export interface SessionCacheEntry {
  note?: StudyNoteRecord | null;
  mindMap?: MindMapRecord | null;
  completedSteps?: Set<number>;
  sectionContext?: string;
  startChunk?: number;
  endChunk?: number;
  lectureSectionIds?: string[];
  outlineGenerateTrigger?: { type: string; counter: number };
  noteGenerating?: boolean;
  mindMapGenerating?: boolean;
  flashcardGenerating?: boolean;
  quizGenerating?: boolean;
}

export function useSessionState(onSessionChange?: () => void, enabled = true) {
  const [activeSession, setActiveSession] = useState<SessionRecord | null>(null);
  const [sessionCache, setSessionCache] = useState<Map<number, SessionCacheEntry>>(new Map());
  const [pollTimedOut, setPollTimedOut] = useState(false);
  const pollStartedAtRef = useRef<number | null>(null);

  // 会话列表由 React Query 统一缓存/去重/轮询；组件只保留“当前选中 + 步骤缓存”。
  const {
    data: sessions = [],
    isLoading: sessionsLoading,
    isError: sessionsError,
    refetch,
  } = useQuery({
    queryKey: queryKeys.sessions,
    queryFn: listSessions,
    enabled,
    refetchInterval: (query) => {
      const data = query.state.data as SessionRecord[] | undefined;
      const hasPending = !!data?.some(
        (s) => s.docStatus && s.docStatus !== "COMPLETED" && s.docStatus !== "FAILED",
      );
      return hasPending && !pollTimedOut ? 2000 : false;
    },
  });

  // 用 ref 跟踪 activeSession，供 updateSessionCache 读取，避免在 setState updater 中嵌套 setState
  const activeSessionRef = useRef<SessionRecord | null>(null);
  useEffect(() => {
    activeSessionRef.current = activeSession;
  }, [activeSession]);

  // 会话列表刷新后同步“当前会话”（保留用户选择，不回到第一个）
  useEffect(() => {
    setActiveSession((cur) => {
      if (!cur?.id) {
        const completed = sessions.find((s) => s.docStatus === "COMPLETED");
        return completed ?? sessions[0] ?? null;
      }
      const updated = sessions.find((s) => s.id === cur.id);
      return updated ?? cur;
    });
  }, [sessions]);

  // 轮询 15 分钟上限：后端卡死时给出明确出口，避免无限“假加载”
  useEffect(() => {
    const hasPending = sessions.some(
      (s) => s.docStatus && s.docStatus !== "COMPLETED" && s.docStatus !== "FAILED",
    );
    if (!hasPending) {
      pollStartedAtRef.current = null;
      if (pollTimedOut) setPollTimedOut(false);
      return;
    }
    if (pollStartedAtRef.current === null) pollStartedAtRef.current = Date.now();
    const remaining = 15 * 60_000 - (Date.now() - pollStartedAtRef.current);
    if (remaining <= 0) {
      setPollTimedOut(true);
      return;
    }
    const timer = setTimeout(() => {
      setPollTimedOut(true);
      toast.info("处理时间较长，请稍后刷新页面查看结果");
    }, remaining);
    return () => clearTimeout(timer);
  }, [sessions, pollTimedOut]);

  const loadSessions = useCallback(async () => {
    const r = await refetch();
    return r.data ?? [];
  }, [refetch]);

  /**
   * 写入指定会话的缓存。异步任务完成时必须传 task 发起时的 sessionId，
   * 不能依赖“当前激活会话”— 用户可能在任务执行期间切换文档。
   */
  const updateSessionCacheFor = useCallback((
    sessionId: number | null | undefined,
    updates: Partial<SessionCacheEntry> | ((prev: SessionCacheEntry) => Partial<SessionCacheEntry>),
  ) => {
    if (!sessionId) return;
    setSessionCache((prev) => {
      const next = new Map(prev);
      const existing = next.get(sessionId) ?? {};
      const resolved = typeof updates === "function" ? updates(existing) : updates;
      next.set(sessionId, { ...existing, ...resolved });
      return next;
    });
  }, []);

  /** 写入当前激活会话（仅用于同步交互；异步回调请用 updateSessionCacheFor） */
  const updateSessionCache = useCallback((updates: Partial<SessionCacheEntry> | ((prev: SessionCacheEntry) => Partial<SessionCacheEntry>)) => {
    updateSessionCacheFor(activeSessionRef.current?.id, updates);
  }, [updateSessionCacheFor]);

  const handleSelectSession = useCallback((sessionId: number) => {
    const s = sessions.find((x) => x.id === sessionId);
    if (s) {
      setActiveSession(s);
      onSessionChange?.();
    }
  }, [sessions, onSessionChange]);

  const handleDeleteDocument = useCallback(async (sessionId: number) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      await deleteDocument(session.docId);
      toast.success("文档已删除");
      if (activeSessionRef.current?.id === sessionId) {
        setActiveSession(null);
        setSessionCache((prev) => {
          const next = new Map(prev);
          next.delete(sessionId);
          return next;
        });
      }
      await loadSessions();
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "删除失败");
    }
  }, [sessions, loadSessions]);

  const handleRetryDocument = useCallback(async (sessionId: number) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      await retryDocument(session.docId);
      toast.success("已重新提交处理");
      await loadSessions();
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "重试失败");
    }
  }, [sessions, loadSessions]);

  const handleRenameDocument = useCallback(async (sessionId: number, newTitle: string) => {
    const session = sessions.find((s) => s.id === sessionId);
    if (!session?.docId) return;
    try {
      await renameDocument(session.docId, newTitle);
      await loadSessions();
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "重命名失败");
    }
  }, [sessions, loadSessions]);

  return {
    sessions,
    activeSession,
    setActiveSession,
    sessionCache,
    setSessionCache,
    loadSessions,
    updateSessionCache,
    updateSessionCacheFor,
    handleSelectSession,
    handleDeleteDocument,
    handleRetryDocument,
    handleRenameDocument,
    sessionsLoading,
    sessionsError,
  };
}
