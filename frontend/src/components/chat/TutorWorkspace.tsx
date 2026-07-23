"use client";
import { useEffect } from "react";
import { ChatRoom } from "./ChatRoom";
import { TutorTopBar } from "./TutorTopBar";

interface TutorWorkspaceProps {
  mode: "docked" | "overlay" | "full";
  open: boolean;
  onClose: () => void;
  onTogglePin: () => void;
  pinned: boolean;
  docUuid: string | null;
  docId: number | null;
  activityType: string | null;
  contextHint: string | null;
  docName: string | null;
  tutorMode?: string;
}

export function TutorWorkspace({
  mode, open, onClose, onTogglePin, pinned,
  docUuid, docId, activityType, contextHint, docName, tutorMode,
}: TutorWorkspaceProps) {
  useEffect(() => {
    if (mode !== "overlay" || !open) return;
    const handler = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    document.addEventListener("keydown", handler);
    document.body.style.overflow = "hidden";
    return () => {
      document.removeEventListener("keydown", handler);
      document.body.style.overflow = "";
    };
  }, [mode, open, onClose]);

  const chatRoom = (
    <ChatRoom docUuid={docUuid} docId={docId} activityType={activityType} contextHint={contextHint} />
  );

  const topBar = (
    <TutorTopBar
      mode={mode}
      docName={docName}
      tutorMode={tutorMode}
      pinned={pinned}
      onClose={onClose}
      onTogglePin={onTogglePin}
    />
  );

  if (mode === "docked") {
    return (
      <aside className="w-[400px] shrink-0 border-l border-border flex flex-col h-full animate-in slide-in-from-right duration-200">
        {topBar}
        <div className="flex-1 min-h-0">{chatRoom}</div>
      </aside>
    );
  }

  if (mode === "full") {
    return (
      <div className="flex flex-col h-full">
        {topBar}
        <div className="flex-1 min-h-0">{chatRoom}</div>
      </div>
    );
  }

  if (!open) return null;

  return (
    <>
      <div
        className="fixed inset-0 z-40 bg-black/40 backdrop-blur-sm transition-opacity duration-200"
        onClick={onClose}
      />
      <div
        role="dialog"
        aria-modal="true"
        aria-label="Merge 导师"
        className="fixed z-50 right-0 top-0 bottom-0 w-full max-w-[512px] flex flex-col bg-card shadow-2xl border-l border-border animate-in slide-in-from-right duration-200"
      >
        {topBar}
        <div className="flex-1 min-h-0">{chatRoom}</div>
      </div>
    </>
  );
}
