"use client";

import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { Upload, FileText, Presentation, Loader2, X, Search, RotateCw } from "lucide-react";
import { DocumentOutlineView, type OutlineGenerateHandler } from "@/components/DocumentOutlineView";
import { ProcessingStatusCard } from "@/components/workspace/ProcessingStatusCard";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import type { SessionRecord } from "@/lib/api";

interface WorkspaceDocumentViewProps {
  activeSession: SessionRecord | null;
  sessions: SessionRecord[];
  uploading: boolean;
  uploadProgress: number;
  dragOver: boolean;
  docSearch: string;
  onDragOverChange: (value: boolean) => void;
  onUpload: (files: File | FileList) => void;
  onCancelUpload: () => void;
  onSearchChange: (value: string) => void;
  onSelectSession: (sessionId: number) => void;
  onDeleteSession: (sessionId: number) => void;
  onRetrySession: (sessionId: number) => void;
  onOpenLectureList: () => void;
  onOpenSlideList: () => void;
  slidesEnabled?: boolean;
  onContextChange: (hint: string) => void;
  onOutlineGenerate: OutlineGenerateHandler;
}

/**
 * 步骤 1：文档大纲 / 处理进度 / 处理失败 / 上传空态。
 * 从 HomePage 拆出，页面只负责编排会话与步骤，不承载上传区细节。
 */
export function WorkspaceDocumentView({
  activeSession,
  sessions,
  uploading,
  uploadProgress,
  dragOver,
  docSearch,
  onDragOverChange,
  onUpload,
  onCancelUpload,
  onSearchChange,
  onSelectSession,
  onDeleteSession,
  onRetrySession,
  onOpenLectureList,
  onOpenSlideList,
  slidesEnabled,
  onContextChange,
  onOutlineGenerate,
}: WorkspaceDocumentViewProps) {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();
  const docId = activeSession?.docId ?? null;
  const docStatus = activeSession?.docStatus ?? null;

  const content = (() => {
  // 已选中文档且处理完成 → 显示大纲视图
  if (activeSession && activeSession.docStatus === "COMPLETED") {
    return (
      <div className="flex h-full flex-col">
        <div className="flex items-center justify-between px-1 pb-2 pt-0.5">
          <span className="text-xs text-muted-foreground">大纲就绪</span>
          <div className="flex items-center gap-1.5">
            <button
              type="button"
              onClick={() => onOpenLectureList()}
              className="inline-flex items-center gap-1 rounded-md border border-border/60 px-2 py-1 text-xs font-medium text-foreground/60 hover:bg-foreground/5 transition-colors shrink-0"
              title="查看本讲义已生成的讲解文稿"
            >
              <FileText className="h-3.5 w-3.5 opacity-60" />
              我的讲解文稿
            </button>
            {slidesEnabled && (
              <button
                type="button"
                onClick={() => onOpenSlideList()}
                className="inline-flex items-center gap-1 rounded-md border border-border/60 px-2 py-1 text-xs font-medium text-foreground/60 hover:bg-foreground/5 transition-colors shrink-0"
                title="查看本讲义已生成的演示文稿"
              >
                <Presentation className="h-3.5 w-3.5 opacity-60" />
                我的演示文稿
              </button>
            )}
          </div>
        </div>
        <div className="min-h-0 flex-1">
          <DocumentOutlineView
            docId={docId}
            docStatus={docStatus}
            embedded
            slidesEnabled={slidesEnabled}
            onContextChange={onContextChange}
            onGenerate={onOutlineGenerate}
          />
        </div>
      </div>
    );
  }
  // 已选中文档但处理中 → 显示处理进度卡片
  if (activeSession && activeSession.docStatus && activeSession.docStatus !== "FAILED") {
    return (
      <div className="flex-1 flex flex-col items-center justify-center gap-6 p-4 md:p-8">
        <ProcessingStatusCard
          fileName={activeSession.fileName ?? activeSession.title}
          status={activeSession.docStatus}
          chunkCount={activeSession.chunkCount}
        />
      </div>
    );
  }
  // 已选中文档但处理失败 → 显示错误提示 + 恢复路径（重试/删除）
  if (activeSession && activeSession.docStatus === "FAILED") {
    return (
      <div className="flex-1 flex flex-col items-center justify-center gap-4 p-4 md:p-8">
        <div className="text-center space-y-2 max-w-md">
          <div className="inline-flex h-16 w-16 items-center justify-center rounded-2xl bg-destructive/10 mb-2">
            <X className="h-7 w-7 text-destructive" />
          </div>
          <h2 className="text-lg font-semibold text-foreground">文档处理失败</h2>
          <p className="text-sm text-muted-foreground">「{activeSession.fileName ?? activeSession.title}」处理时出错，可重新解析或删除后重新上传。</p>
        </div>
        <div className="flex flex-wrap items-center justify-center gap-2">
          <Button
            size="sm"
            className="rounded-xl gap-1.5"
            onClick={() => onRetrySession(activeSession.id)}
          >
            <RotateCw className="h-3.5 w-3.5" />
            重新解析
          </Button>
          <Button
            variant="outline"
            size="sm"
            className="rounded-xl gap-1.5 text-destructive hover:text-destructive hover:bg-destructive/10"
            onClick={async () => {
              const ok = await confirm({
                title: `删除「${activeSession.fileName ?? activeSession.title}」？`,
                description: "此操作将删除文档及所有关联的闪卡、测验、笔记等数据，不可恢复。",
                confirmLabel: "删除",
                destructive: true,
              });
              if (ok) onDeleteSession(activeSession.id);
            }}
          >
            <X className="h-3.5 w-3.5" />
            删除文档
          </Button>
        </div>
      </div>
    );
  }
  // 未选中文档 → 显示上传+文档列表
  return (
    <div className="flex-1 flex flex-col items-center justify-center gap-4 md:gap-6 p-4 md:p-8">
      <div className="text-center space-y-2 max-w-md">
        <div className="inline-flex h-16 w-16 items-center justify-center rounded-2xl bg-primary/10 mb-2">
          <Upload className="h-7 w-7 text-primary" />
        </div>
        <h2 className="text-xl font-brand-heading text-foreground">上传一份讲义，开始像读书一样学习</h2>
        <p className="text-sm text-muted-foreground leading-relaxed">
          AI 会自动解析文档、生成笔记和闪卡，三分钟后你就能开始复习。
        </p>
      </div>

      <label
        className={cn(
          "flex flex-col items-center gap-2 md:gap-3 rounded-2xl border-2 border-dashed p-6 md:p-10 cursor-pointer transition-all",
          "border-muted-foreground/25 hover:border-primary/50 hover:bg-primary/5",
          "w-full max-w-lg",
          dragOver && "border-primary bg-primary/5 ring-2 ring-primary/20",
        )}
        onDragOver={(e) => e.preventDefault()}
        onDragEnter={() => onDragOverChange(true)}
        onDragLeave={() => onDragOverChange(false)}
        onDrop={(e) => {
          e.preventDefault();
          onDragOverChange(false);
          if (e.dataTransfer.files.length > 0) onUpload(e.dataTransfer.files);
        }}
      >
        <Upload className="h-6 w-6 text-muted-foreground/50" />
        <span className="text-sm text-muted-foreground">
          拖拽文件到此处，或<span className="text-primary font-medium">点击选择</span>
        </span>
        <span className="text-xs text-muted-foreground/50">PDF · DOCX · PPTX · TXT · 图片 · Markdown · HTML · Excel · CSV</span>
        <input
          type="file"
          multiple
          accept=".pdf,.doc,.docx,.ppt,.pptx,.txt,.md,.html,.htm,.xlsx,.csv,.jpg,.jpeg,.png,.bmp,.tiff,image/*,application/pdf,text/plain,application/msword,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation,text/markdown,text/html,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,text/csv"
          onChange={(e) => {
            const files = e.target.files;
            if (files && files.length > 0) onUpload(files);
            e.target.value = "";
          }}
          className="hidden"
        />
      </label>

      {uploading && (
        <div className="w-full max-w-lg space-y-2">
          <div className="flex items-center justify-between text-sm">
            <span className="flex items-center gap-2 text-muted-foreground">
              <Loader2 className="h-3.5 w-3.5 animate-spin" />
              {uploadProgress < 80 ? "正在上传文件..." : "上传完成，准备处理..."}
            </span>
            <span className="flex items-center gap-2 text-xs text-muted-foreground">
              {uploadProgress}%
              <button
                type="button"
                onClick={onCancelUpload}
                className="rounded-md px-2 py-1 text-xs text-muted-foreground hover:text-destructive hover:bg-destructive/10 transition-colors"
                title="取消上传"
              >
                取消
              </button>
            </span>
          </div>
          <div className="relative h-2 w-full overflow-hidden rounded-full bg-muted/50" role="progressbar" aria-valuenow={uploadProgress} aria-valuemin={0} aria-valuemax={100} aria-label="文件上传进度">
            <div
              className="absolute inset-y-0 left-0 rounded-full bg-gradient-to-r from-primary/70 to-primary transition-all duration-500 ease-out"
              style={{ width: `${uploadProgress}%` }}
            />
            {uploadProgress < 100 && (
              <div className="absolute inset-y-0 left-0 rounded-full bg-gradient-to-r from-transparent via-white/20 to-transparent animate-[shimmer_1.5s_ease-in-out_infinite]" style={{ width: `${uploadProgress}%` }} />
            )}
          </div>
        </div>
      )}

      {!uploading && sessions.length > 0 && (
        <div className="w-full max-w-lg space-y-2">
          <div className="flex items-center gap-2">
            <p className="text-xs text-muted-foreground/60 font-medium px-1">已上传文档</p>
            {sessions.length > 3 && (
              <div className="relative flex-1">
                <Search className="absolute left-2 top-1/2 -translate-y-1/2 h-3 w-3 text-muted-foreground/30" />
                <input
                  type="text"
                  value={docSearch}
                  onChange={(e) => onSearchChange(e.target.value)}
                  placeholder="搜索..."
                  className="w-full rounded-md border border-border/50 bg-muted/20 pl-6 pr-2 py-1 text-[11px] outline-none focus:border-primary/30"
                />
              </div>
            )}
          </div>
          {sessions
            .filter((s) => !docSearch || (s.fileName ?? s.title).toLowerCase().includes(docSearch.toLowerCase()))
            .map((s) => (
            <div
              key={s.id}
              role="button"
              tabIndex={0}
              aria-label={`选择文档：${s.fileName ?? s.title}`}
              onClick={() => onSelectSession(s.id)}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") {
                  e.preventDefault();
                  onSelectSession(s.id);
                }
              }}
              className={cn(
                "group flex items-center gap-2 rounded-lg px-3 py-2 text-sm cursor-pointer transition-all",
                activeSession?.id === s.id
                  ? "bg-primary/10 ring-1 ring-primary/30 text-foreground font-medium"
                  : "hover:bg-muted text-muted-foreground",
              )}
            >
              <FileText className="h-3.5 w-3.5 shrink-0" />
              <span className="flex-1 truncate">{s.fileName ?? s.title}</span>
              {s.docStatus && s.docStatus !== "COMPLETED" && s.docStatus !== "FAILED" && (
                <span className="text-[11px] text-muted-foreground/60 shrink-0">
                  {s.docStatus === "UPLOADING" ? "上传中" : s.chunkCount ? `${s.chunkCount}片` : "处理中"}
                </span>
              )}
              <button
                type="button"
                onClick={async (e) => {
                  e.stopPropagation();
                  const ok = await confirm({
                    title: `删除「${s.fileName ?? s.title}」？`,
                    description: "此操作将删除文档及所有关联的闪卡、测验、笔记等数据，不可恢复。",
                    confirmLabel: "删除",
                    destructive: true,
                  });
                  if (ok) onDeleteSession(s.id);
                }}
                className="opacity-0 max-md:opacity-100 group-hover:opacity-100 p-0.5 max-md:p-1.5 max-md:min-w-[44px] max-md:min-h-[44px] rounded active:bg-destructive/10 hover:bg-destructive/10 text-muted-foreground hover:text-destructive transition-all shrink-0"
                title="删除文档"
              >
                <X className="h-3 w-3" />
              </button>
              <span
                className={cn(
                  "inline-block h-1.5 w-1.5 rounded-full shrink-0",
                  s.docStatus === "COMPLETED"
                    ? "bg-emerald-500"
                    : s.docStatus === "FAILED"
                      ? "bg-destructive"
                      : s.docStatus === "PROCESSING"
                        ? "bg-blue-400 animate-pulse"
                        : "bg-blue-400 animate-pulse",
                )}
              />
            </div>
          ))}
        </div>
      )}
    </div>
  );

  })();

  return (
    <>
      {content}
      {confirmDialog}
    </>
  );
}
