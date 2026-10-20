"use client";

import dynamic from "next/dynamic";
import { Loader2 } from "lucide-react";
import { getStudyNote, type SessionRecord } from "@/lib/api";
import type { SessionCacheEntry } from "@/hooks/useSessionState";

const EMPTY_STEPS = new Set<number>();

function LazyViewFallback() {
  return (
    <div className="flex flex-1 items-center justify-center py-10">
      <Loader2 className="h-5 w-5 animate-spin text-muted-foreground/50" />
    </div>
  );
}

// 步骤 2-6 按需加载：未进入该步骤不下载对应 chunk
const StudyNoteView = dynamic(() => import("@/components/StudyNoteView").then((m) => m.StudyNoteView), { ssr: false, loading: LazyViewFallback });
const MindMapView = dynamic(() => import("@/components/MindMapView").then((m) => m.MindMapView), { ssr: false, loading: LazyViewFallback });
const FlashcardView = dynamic(() => import("@/components/FlashcardView").then((m) => m.FlashcardView), { ssr: false, loading: LazyViewFallback });
const QuizView = dynamic(() => import("@/components/QuizView").then((m) => m.QuizView), { ssr: false, loading: LazyViewFallback });
const FlowNoteView = dynamic(() => import("@/components/FlowNoteView").then((m) => m.FlowNoteView), { ssr: false, loading: LazyViewFallback });

interface WorkspaceStepContentProps {
  currentStep: number;
  session: SessionRecord | null;
  cache: SessionCacheEntry | undefined;
  studyMode: string;
  examTrack: string | null;
  onContextChange: (hint: string) => void;
  onTriggerConsumed: () => void;
  updateSessionCacheFor: (
    sessionId: number | null | undefined,
    updates: Partial<SessionCacheEntry> | ((prev: SessionCacheEntry) => Partial<SessionCacheEntry>),
  ) => void;
}

/**
 * 学习工作区步骤 2-6 的内容路由。
 * 从 HomePage 拆出，避免页面同时承担导航壳、上传态、缓存同步与所有步骤视图。
 */
export function WorkspaceStepContent({
  currentStep,
  session,
  cache,
  studyMode,
  examTrack,
  onContextChange,
  onTriggerConsumed,
  updateSessionCacheFor,
}: WorkspaceStepContentProps) {
  const docId = session?.docId ?? null;
  const docStatus = session?.docStatus ?? null;
  const docUuid = session?.docUuid ?? null;
  const sessionId = session?.id ?? null;

  switch (currentStep) {
    case 2:
      return (
        <StudyNoteView
          docId={docId}
          docStatus={docStatus}
          embedded
          onContextChange={onContextChange}
          sectionContext={cache?.sectionContext}
          startChunk={cache?.startChunk}
          endChunk={cache?.endChunk}
          studyMode={studyMode}
          examTrack={examTrack ?? undefined}
          generateTrigger={cache?.outlineGenerateTrigger}
          onTriggerConsumed={onTriggerConsumed}
          generating={cache?.noteGenerating}
          onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { noteGenerating: v })}
          onGenerated={() => {
            if (docId) void getStudyNote(docId).then((n) => updateSessionCacheFor(sessionId, { note: n }));
            updateSessionCacheFor(sessionId, (prev) => ({
              completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 2]),
            }));
          }}
        />
      );

    case 3:
      return (
        <MindMapView
          docId={docId}
          docStatus={docStatus}
          embedded
          onContextChange={onContextChange}
          sectionContext={cache?.sectionContext}
          startChunk={cache?.startChunk}
          endChunk={cache?.endChunk}
          studyMode={studyMode}
          examTrack={examTrack ?? undefined}
          generateTrigger={cache?.outlineGenerateTrigger}
          onTriggerConsumed={onTriggerConsumed}
          generating={cache?.mindMapGenerating}
          onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { mindMapGenerating: v })}
          onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({
            completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 3]),
          }))}
        />
      );

    case 4:
      return (
        <FlashcardView
          docId={docId}
          docUuid={docUuid}
          sessionId={sessionId}
          embedded
          onContextChange={onContextChange}
          sectionContext={cache?.sectionContext}
          startChunk={cache?.startChunk}
          endChunk={cache?.endChunk}
          generateTrigger={cache?.outlineGenerateTrigger}
          onTriggerConsumed={onTriggerConsumed}
          generating={cache?.flashcardGenerating}
          onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { flashcardGenerating: v })}
          onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({
            completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 4]),
          }))}
        />
      );

    case 5:
      return (
        <QuizView
          docId={docId}
          docUuid={docUuid}
          sessionId={sessionId}
          embedded
          onContextChange={onContextChange}
          sectionContext={cache?.sectionContext}
          startChunk={cache?.startChunk}
          endChunk={cache?.endChunk}
          generateTrigger={cache?.outlineGenerateTrigger}
          onTriggerConsumed={onTriggerConsumed}
          generating={cache?.quizGenerating}
          onGeneratingChange={(v) => updateSessionCacheFor(sessionId, { quizGenerating: v })}
          onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({
            completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 5]),
          }))}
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
          onContextChange={onContextChange}
          onGenerated={() => updateSessionCacheFor(sessionId, (prev) => ({
            completedSteps: new Set([...(prev.completedSteps ?? EMPTY_STEPS), 6]),
          }))}
        />
      );

    default:
      return null;
  }
}
