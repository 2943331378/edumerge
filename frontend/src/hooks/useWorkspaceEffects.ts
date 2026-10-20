"use client";

import { useEffect, useRef } from "react";
import { toast } from "sonner";
import {
  getStudyNote,
  listFlowNotes,
  listFlashcards,
  listMindMaps,
  listQuizzes,
  type SessionRecord,
} from "@/lib/api";
import { track } from "@/lib/analytics";
import type { SessionCacheEntry } from "@/hooks/useSessionState";

type UpdateSessionCacheFor = (
  sessionId: number | null | undefined,
  updates: Partial<SessionCacheEntry> | ((prev: SessionCacheEntry) => Partial<SessionCacheEntry>),
) => void;

/**
 * 文档处理完成 → 跨会话提示一次，并给出“生成笔记”快捷动作。
 * 用 ref 保存上一次 sessions，避免 React Query 轮询导致重复 toast。
 */
export function useDocumentCompletionToast(
  sessions: SessionRecord[],
  onOpenNote: (session: SessionRecord) => void,
) {
  const prevSessionsRef = useRef(sessions);
  const onOpenNoteRef = useRef(onOpenNote);
  onOpenNoteRef.current = onOpenNote;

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
            onClick: () => onOpenNoteRef.current(s),
          },
          duration: 8000,
        });
        track({ type: "processing_complete", durationMs: 0 });
      }
    }
  }, [sessions]);
}

/**
 * 页面刷新/切换文档后，根据已有内容恢复步骤 2-6 的完成状态。
 * 只依赖 docId/docStatus，避免轮询刷新 sessions 时重复拉取五类内容。
 */
export function useRestoreCompletedSteps(
  activeSession: SessionRecord | null,
  updateSessionCacheFor: UpdateSessionCacheFor,
) {
  const restoreKey = activeSession?.docId ?? null;
  const restoreSessionId = activeSession?.id ?? null;
  const docStatus = activeSession?.docStatus ?? null;

  useEffect(() => {
    if (!restoreKey || docStatus !== "COMPLETED") return;
    let cancelled = false;
    (async () => {
      const [studyNote, maps, cards, quizzes, flowNotes] = await Promise.all([
        getStudyNote(restoreKey).catch(() => null),
        listMindMaps(restoreKey).catch(() => []),
        listFlashcards(restoreKey).catch(() => []),
        listQuizzes(restoreKey).catch(() => []),
        listFlowNotes(restoreKey).catch(() => []),
      ]);
      if (cancelled) return;
      updateSessionCacheFor(restoreSessionId, (prev) => {
        const next = new Set(prev.completedSteps ?? new Set<number>());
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
  }, [restoreKey, restoreSessionId, docStatus, updateSessionCacheFor]);
}
