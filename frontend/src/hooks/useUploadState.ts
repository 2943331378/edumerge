import { useState, useCallback, useRef } from "react";
import { toast } from "sonner";
import type { SessionRecord } from "@/lib/api";
import { uploadDocument, listSessions } from "@/lib/api";

export interface UploadCompleteInfo {
  fileName: string;
  sessionId: number;
}

export function useUploadState(
  loadSessions: () => Promise<unknown>,
  setActiveSession: (s: SessionRecord | null) => void,
  setCurrentStep: (s: number) => void,
  onUploadComplete?: (info: UploadCompleteInfo) => void,
  /** 有正在学习的会话时不抢占 activeSession/步骤 — 异步完成不打断当前任务 */
  hasActiveSession = false,
) {
  const [uploading, setUploading] = useState(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const uploadingRef = useRef(false);
  const abortRef = useRef<AbortController | null>(null);

  /** 取消上传 — 大文件传错不再只能干等（XHR abort，多文件批只取消未开始的部分） */
  const cancelUpload = useCallback(() => {
    abortRef.current?.abort();
    abortRef.current = null;
  }, []);

  const handleUpload = useCallback(async (file: File | FileList) => {
    if (uploadingRef.current) return;
    const files = file instanceof FileList ? Array.from(file) : [file];
    if (files.length === 0) return;
    uploadingRef.current = true;
    setUploading(true);
    setUploadProgress(0);
    const controller = new AbortController();
    abortRef.current = controller;
    let lastResult: { fileName: string; sessionId: number } | null = null;
    let cancelled = false;
    try {
      for (let i = 0; i < files.length; i++) {
        const result = await uploadDocument(files[i], (p) => {
          const overall = ((i * 100 + p) / files.length);
          setUploadProgress(Math.round(overall));
        }, controller.signal);
        toast.success(`${result.fileName} 上传成功，正在后台处理`);
        lastResult = { fileName: result.fileName, sessionId: result.sessionId };
      }
      setUploadProgress(100);
      await loadSessions();
      // 仅在用户没有正在学习的会话时自动选中新文档；否则只通知不抢占
      if (!hasActiveSession) {
        const list = await listSessions();
        if (list.length > 0) {
          setActiveSession(list[0]);
          setCurrentStep(1);
        }
      }
      if (lastResult && onUploadComplete) {
        onUploadComplete(lastResult);
      }
    } catch (err) {
      if (err instanceof DOMException && err.name === "AbortError") {
        cancelled = true;
        toast.info("已取消上传");
      } else {
        toast.error(err instanceof Error ? err.message : "上传失败");
      }
    } finally {
      abortRef.current = null;
      uploadingRef.current = false;
      setUploading(false);
      if (cancelled) setUploadProgress(0);
    }
  }, [loadSessions, setActiveSession, setCurrentStep, onUploadComplete, hasActiveSession]);

  return { uploading, uploadProgress, handleUpload, cancelUpload };
}
