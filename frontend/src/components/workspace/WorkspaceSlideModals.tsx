"use client";

import dynamic from "next/dynamic";

const SlideGeneratePanel = dynamic(
  () => import("@/components/slide/SlideGeneratePanel").then((m) => m.SlideGeneratePanel),
  { ssr: false, loading: () => null },
);
const SlideViewModal = dynamic(
  () => import("@/components/slide/SlideGeneratePanel").then((m) => m.SlideViewModal),
  { ssr: false, loading: () => null },
);
const SlideListModal = dynamic(
  () => import("@/components/slide/SlideListModal").then((m) => m.SlideListModal),
  { ssr: false, loading: () => null },
);

export interface SlideGenParams {
  sectionContext?: string;
  startChunk?: number;
  endChunk?: number;
}

interface WorkspaceSlideModalsProps {
  docId: number | null;
  docTitle?: string;
  generateOpen: boolean;
  genParams?: SlideGenParams;
  listOpen: boolean;
  viewId: number | null;
  onCloseGenerate: () => void;
  onCloseList: () => void;
  onCloseView: () => void;
  onOpenView: (slideId: number) => void;
}

/**
 * 演示文稿三件套：生成面板、播放器、历史列表。按需加载，未打开时不下载。
 * 与 WorkspaceLectureModals 同构；数据由 slide 组件内部自取（/slides/*）。
 */
export function WorkspaceSlideModals({
  docId,
  docTitle,
  generateOpen,
  genParams,
  listOpen,
  viewId,
  onCloseGenerate,
  onCloseList,
  onCloseView,
  onOpenView,
}: WorkspaceSlideModalsProps) {
  return (
    <>
      {generateOpen && docId && (
        <SlideGeneratePanel
          docId={docId}
          title={docTitle}
          params={genParams}
          onClose={onCloseGenerate}
          onComplete={(slideId) => {
            onCloseGenerate();
            onOpenView(slideId);
          }}
        />
      )}
      {listOpen && docId && (
        <SlideListModal
          docId={docId}
          onClose={onCloseList}
          onOpen={(slideId) => {
            onCloseList();
            onOpenView(slideId);
          }}
        />
      )}
      {viewId != null && (
        <SlideViewModal slideId={viewId} title={docTitle} onClose={onCloseView} />
      )}
    </>
  );
}
