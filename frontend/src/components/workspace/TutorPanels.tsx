"use client";

import dynamic from "next/dynamic";
import type { SessionRecord } from "@/lib/api";

const TutorWorkspace = dynamic(
  () => import("@/components/chat/TutorWorkspace").then((m) => m.TutorWorkspace),
  { ssr: false, loading: () => null },
);

const STEP_ACTIVITY_MAP: Record<number, string | null> = {
  1: null,
  2: "notes",
  3: "mindmap",
  4: "flashcards",
  5: "quiz",
  6: "flownote",
};

interface TutorPanelsProps {
  chatOpen: boolean;
  mode: "docked" | "overlay";
  pinned: boolean;
  session: SessionRecord | null;
  currentStep: number;
  contextHint: string;
  onClose: () => void;
  onTogglePin: () => void;
}

/** AI 导师的两种形态：桌面 docked 侧栏或 overlay 浮层（共用同一份会话上下文）。 */
export function TutorPanels({
  chatOpen,
  mode,
  pinned,
  session,
  currentStep,
  contextHint,
  onClose,
  onTogglePin,
}: TutorPanelsProps) {
  const common = {
    onClose,
    onTogglePin,
    pinned,
    docUuid: session?.docUuid ?? null,
    docId: session?.docId ?? null,
    activityType: STEP_ACTIVITY_MAP[currentStep] ?? null,
    contextHint: contextHint || null,
    docName: session ? (session.fileName ?? session.title) : null,
  };

  return (
    <>
      {chatOpen && mode === "docked" && (
        <TutorWorkspace mode="docked" open={chatOpen} {...common} />
      )}
      <TutorWorkspace mode="overlay" open={chatOpen && mode === "overlay"} {...common} />
    </>
  );
}
