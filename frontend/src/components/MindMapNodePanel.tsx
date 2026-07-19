"use client";

import { cn } from "@/lib/utils";
import { X, Lightbulb, Code, AlertTriangle, FileText } from "lucide-react";

export interface NodeDataItem {
  heading: string;
  technique?: string;
  code?: string;
  mistake?: string;
  examRef?: string;
}

interface MindMapNodePanelProps {
  node: NodeDataItem | null;
  open: boolean;
  onClose: () => void;
}

export function MindMapNodePanel({ node, open, onClose }: MindMapNodePanelProps) {
  if (!open || !node) return null;

  const hasContent = node.technique || node.code || node.mistake || node.examRef;

  return (
    <>
      {/* Backdrop — mobile only */}
      <div
        className="md:hidden fixed inset-0 z-40 bg-black/40 backdrop-blur-sm"
        onClick={onClose}
      />

      {/* Panel */}
      <div
        className={cn(
          "fixed z-50 flex flex-col bg-card border border-border shadow-2xl overflow-y-auto",
          // Desktop: right side panel
          "md:right-0 md:top-0 md:bottom-0 md:w-[340px] md:max-w-[85vw] md:border-l md:animate-in md:slide-in-from-right md:duration-200",
          // Mobile: bottom sheet
          "max-md:inset-x-0 max-md:bottom-0 max-md:max-h-[60vh] max-md:rounded-t-2xl max-md:animate-in max-md:slide-in-from-bottom max-md:duration-200",
        )}
      >
        {/* Header */}
        <div className="flex items-center justify-between px-4 py-3 border-b border-border/50">
          <h3 className="text-sm font-semibold text-foreground truncate pr-2">
            {node.heading}
          </h3>
          <button
            type="button"
            onClick={onClose}
            className="h-7 w-7 flex items-center justify-center rounded-lg text-muted-foreground hover:text-foreground hover:bg-muted transition-all shrink-0"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {/* Content */}
        <div className="flex-1 p-4 space-y-4">
          {!hasContent && (
            <p className="text-xs text-muted-foreground/60 text-center py-6">
              该导图为旧版本生成，可重新生成以获取解题技巧
            </p>
          )}

          {node.technique && (
            <Section icon={<Lightbulb className="h-4 w-4 text-amber-500" />} title="解题技巧">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.technique}</p>
            </Section>
          )}

          {node.code && (
            <Section icon={<Code className="h-4 w-4 text-blue-500" />} title="代码模板">
              <pre className="rounded-lg bg-muted/60 p-3 text-xs text-foreground/80 overflow-x-auto leading-relaxed">
                <code>{node.code}</code>
              </pre>
            </Section>
          )}

          {node.mistake && (
            <Section icon={<AlertTriangle className="h-4 w-4 text-orange-500" />} title="易错点">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.mistake}</p>
            </Section>
          )}

          {node.examRef && (
            <Section icon={<FileText className="h-4 w-4 text-emerald-500" />} title="真题引用">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.examRef}</p>
            </Section>
          )}
        </div>
      </div>
    </>
  );
}

function Section({
  icon,
  title,
  children,
}: {
  icon: React.ReactNode;
  title: string;
  children: React.ReactNode;
}) {
  return (
    <div>
      <div className="flex items-center gap-1.5 mb-1.5">
        {icon}
        <span className="text-[11px] font-semibold text-muted-foreground/70 uppercase tracking-wider">
          {title}
        </span>
      </div>
      {children}
    </div>
  );
}
