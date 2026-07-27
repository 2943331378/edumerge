"use client";
import { useEffect, useState, useRef } from "react";
import { ChatRoom } from "./ChatRoom";
import { TutorTopBar } from "./TutorTopBar";
import { MemoryPanel } from "./MemoryPanel";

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
  const [memoryOpen, setMemoryOpen] = useState(false);
  const [tutorWidth, setTutorWidth] = useState(420);
  const overlayRef = useRef<HTMLDivElement>(null);

  const startResize = (e: React.MouseEvent) => {
    e.preventDefault();
    const startX = e.clientX;
    const startW = tutorWidth;
    const onMove = (ev: MouseEvent) => {
      const delta = startX - ev.clientX; // 鼠标左移 → 面板变宽
      setTutorWidth(Math.min(720, Math.max(320, startW + delta)));
    };
    const onUp = () => {
      document.removeEventListener("mousemove", onMove);
      document.removeEventListener("mouseup", onUp);
      document.body.style.cursor = "";
      document.body.style.userSelect = "";
    };
    document.addEventListener("mousemove", onMove);
    document.addEventListener("mouseup", onUp);
    document.body.style.cursor = "col-resize";
    document.body.style.userSelect = "none";
  };

  useEffect(() => {
    if (mode !== "overlay" || !open) return;
    const handler = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    // Focus trap: keep Tab cycling within the dialog
    const trapFocus = (e: KeyboardEvent) => {
      if (e.key !== "Tab" || !overlayRef.current) return;
      const focusable = overlayRef.current.querySelectorAll<HTMLElement>(
        'button:not([disabled]), [href], input:not([disabled]), textarea:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])'
      );
      if (focusable.length === 0) return;
      const first = focusable[0];
      const last = focusable[focusable.length - 1];
      if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
      else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
    };
    document.addEventListener("keydown", handler);
    document.addEventListener("keydown", trapFocus);
    document.body.style.overflow = "hidden";
    return () => {
      document.removeEventListener("keydown", handler);
      document.removeEventListener("keydown", trapFocus);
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
      onOpenMemory={() => setMemoryOpen(true)}
    />
  );

  const chatArea = (
    <div className="flex-1 min-h-0 relative">
      {chatRoom}
      <MemoryPanel open={memoryOpen} onClose={() => setMemoryOpen(false)} />
    </div>
  );

  if (mode === "docked") {
    return (
      <aside style={{ width: tutorWidth }} className="shrink-0 border-l border-border flex flex-col h-full animate-in slide-in-from-right duration-200 motion-reduce:animate-none relative">
        <div
          onMouseDown={startResize}
          className="absolute left-0 top-0 bottom-0 w-1.5 -translate-x-1/2 cursor-col-resize hover:bg-primary/40 transition-colors z-50"
          aria-label="拖拽调整宽度"
          role="separator"
        />
        {topBar}
        {chatArea}
      </aside>
    );
  }

  if (mode === "full") {
    return (
      <div className="flex flex-col h-full">
        {topBar}
        {chatArea}
      </div>
    );
  }

  if (!open) return null;

  return (
    <>
      <div
        className="fixed inset-0 z-40 bg-black/40 backdrop-blur-sm transition-opacity duration-200 motion-reduce:transition-none"
        onClick={onClose}
      />
      <div
        ref={overlayRef}
        role="dialog"
        aria-modal="true"
        aria-label="Merge 导师"
        className="fixed z-50 flex flex-col bg-card shadow-lg border-border animate-in duration-200 motion-reduce:animate-none right-0 top-0 bottom-0 w-full max-w-[512px] border-l slide-in-from-right max-md:inset-x-0 max-md:bottom-0 max-md:top-auto max-md:max-h-[60vh] max-md:max-w-none max-md:rounded-t-2xl max-md:border-t max-md:border-l-0 max-md:slide-in-from-bottom"
      >
        {topBar}
        {chatArea}
      </div>
    </>
  );
}
