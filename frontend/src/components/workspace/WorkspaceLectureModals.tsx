"use client";

import dynamic from "next/dynamic";
import type { SessionRecord } from "@/lib/api";
import type { SessionCacheEntry } from "@/hooks/useSessionState";

const LectureGenerateModal = dynamic(
  () => import("@/components/lecture/LectureGenerateModal").then((m) => m.LectureGenerateModal),
  { ssr: false, loading: () => null },
);
const LectureViewModal = dynamic(
  () => import("@/components/lecture/LectureGenerateModal").then((m) => m.LectureViewModal),
  { ssr: false, loading: () => null },
);
const LectureListModal = dynamic(
  () => import("@/components/lecture/LectureListModal").then((m) => m.LectureListModal),
  { ssr: false, loading: () => null },
);

interface WorkspaceLectureModalsProps {
  session: SessionRecord | null;
  cache: SessionCacheEntry | undefined;
  studyMode: string;
  examTrack: string | null;
  panelOpen: boolean;
  viewId: number | null;
  listOpen: boolean;
  onClosePanel: () => void;
  onOpenView: (lectureId: number) => void;
  onCloseView: () => void;
  onCloseList: () => void;
  onOpenFromList: (lectureId: number) => void;
}

/** 讲解文稿三件套：生成向导、播放器、历史列表。按需加载，未打开时不下载。 */
export function WorkspaceLectureModals({
  session,
  cache,
  studyMode,
  examTrack,
  panelOpen,
  viewId,
  listOpen,
  onClosePanel,
  onOpenView,
  onCloseView,
  onCloseList,
  onOpenFromList,
}: WorkspaceLectureModalsProps) {
  return (
    <>
      {panelOpen && session && (
        <LectureGenerateModal
          docId={session.docId}
          title={session.fileName ?? session.title}
          sectionContext={cache?.sectionContext}
          startChunk={cache?.startChunk}
          endChunk={cache?.endChunk}
          sectionIds={cache?.lectureSectionIds}
          initialTone={studyMode === "EXAM" ? "EXAM" : "UNDERSTAND"}
          examTrack={examTrack ?? undefined}
          onClose={onClosePanel}
          onOpen={onOpenView}
        />
      )}
      {viewId && <LectureViewModal lectureId={viewId} title="讲解文稿" onClose={onCloseView} />}
      {listOpen && session && (
        <LectureListModal docId={session.docId} onClose={onCloseList} onOpen={onOpenFromList} />
      )}
    </>
  );
}
