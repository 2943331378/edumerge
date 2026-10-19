import { useState, useCallback, useEffect, useRef } from "react";
import { toast } from "sonner";
import type { SessionRecord, MindMapRecord, StudyNoteRecord } from "@/lib/api";
import { listSessions, deleteDocument, retryDocument, renameDocument } from "@/lib/api";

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

export function useSessionState(onSessionChange?: () => void) {
  const [sessions, setSessions] = useState<SessionRecord[]>([]);
  const [activeSession, setActiveSession] = useState<SessionRecord | null>(null);
  const [sessionCache, setSessionCache] = useState<Map<number, SessionCacheEntry>>(new Map());
  const [sessionsLoading, setSessionsLoading] = useState(true);
  const [sessionsError, setSessionsError] = useState(false);

  // 用 ref 跟踪 activeSession，供 updateSessionCache 读取，避免在 setState updater 中嵌套 setState
  const activeSessionRef = useRef<SessionRecord | null>(null);
  useEffect(() => {
    activeSessionRef.current = activeSession;
  }, [activeSession]);

  const loadSessions = useCallback(async () => {
    try {
      setSessionsLoading(true);
      setSessionsError(false);
      const list = await listSessions();
      setSessions(list);
      setActiveSession((cur) => {
        if (!cur?.id) {
          const completed = list.find((s) => s.docStatus === "COMPLETED");
          return completed ?? list[0] ?? null;
        }
        const updated = list.find((s) => s.id === cur.id);
        return updated ?? cur;
      });
    } catch {
      setSessionsError(true);
      toast.error("加载会话列表失败");
    }
    finally { setSessionsLoading(false); }
  }, []);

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
