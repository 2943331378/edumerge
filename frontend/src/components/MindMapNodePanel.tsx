"use client";

import { cn } from "@/lib/utils";
import {
  X, Lightbulb, Code, AlertTriangle, FileText,
  BookOpen, HelpCircle, GitFork,
} from "lucide-react";

/**
 * 思维导图节点增强数据 — 兼容两套模式字段：
 * - 理解模式(UNDERSTAND): essence / why / analogy / connection
 * - 应试模式(EXAM): examPoint / questionType / technique / code / mistake / examRef / weight
 * 旧版本数据（仅有 technique/code/mistake/examRef）仍可正常显示。
 */
export interface NodeDataItem {
  heading: string;
  // ── 理解模式字段 ──
  essence?: string;
  why?: string;
  analogy?: string;
  connection?: string;
  // ── 应试模式字段 ──
  examPoint?: string;
  questionType?: string;
  technique?: string;
  code?: string;
  mistake?: string;
  examRef?: string;
  weight?: string;
}

interface MindMapNodePanelProps {
  node: NodeDataItem | null;
  open: boolean;
  onClose: () => void;
}

export function MindMapNodePanel({ node, open, onClose }: MindMapNodePanelProps) {
  if (!open || !node) return null;

  const hasUnderstand = !!(node.essence || node.why || node.analogy || node.connection);
  const hasExam = !!(node.examPoint || node.questionType || node.technique || node.mistake || node.examRef);
  const hasContent = hasUnderstand || hasExam;
  // 模式推断：有理解字段→理解模式；否则有应试字段→应试模式；都没有→旧版本
  const mode: "understand" | "exam" | "legacy" = hasUnderstand ? "understand" : hasExam ? "exam" : "legacy";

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
          "fixed z-50 flex flex-col bg-card border border-border shadow-lg overflow-y-auto",
          // Desktop: right side panel
          "md:right-0 md:top-0 md:bottom-0 md:w-[340px] md:max-w-[85vw] md:border-l md:animate-in md:slide-in-from-right md:duration-200",
          // Mobile: bottom sheet
          "max-md:inset-x-0 max-md:bottom-0 max-md:max-h-[60vh] max-md:rounded-t-2xl max-md:animate-in max-md:slide-in-from-bottom max-md:duration-200",
        )}
      >
        {/* Header */}
        <div className="flex items-center justify-between px-4 py-3 border-b border-border/50">
          <div className="flex items-center gap-2 min-w-0 pr-2">
            <h3 className="text-sm font-semibold text-foreground truncate">{node.heading}</h3>
            {mode !== "legacy" && (
              <span
                className={cn(
                  "shrink-0 rounded-full px-1.5 py-0.5 text-[11px] font-medium",
                  mode === "understand"
                    ? "bg-teal-500/10 text-teal-600 dark:text-teal-400"
                    : "bg-amber-500/10 text-amber-600 dark:text-amber-400",
                )}
              >
                {mode === "understand" ? "理解" : "应试"}
              </span>
            )}
          </div>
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
              该导图为旧版本生成，可重新生成以获取详细解读
            </p>
          )}

          {/* ── 应试模式：考点元信息 ── */}
          {(node.examPoint || node.questionType || node.weight) && (
            <div className="rounded-lg bg-muted/40 p-2.5 space-y-1">
              {node.examPoint && (
                <div className="flex items-start gap-1.5 text-xs">
                  <span className="text-muted-foreground shrink-0">考点</span>
                  <span className="text-foreground/80 font-medium">{node.examPoint}</span>
                </div>
              )}
              {node.questionType && (
                <div className="flex items-start gap-1.5 text-xs">
                  <span className="text-muted-foreground shrink-0">题型</span>
                  <span className="text-foreground/80">{node.questionType}</span>
                </div>
              )}
              {node.weight && (
                <div className="flex items-start gap-1.5 text-xs">
                  <span className="text-muted-foreground shrink-0">权重</span>
                  <span
                    className={cn(
                      "rounded px-1.5 py-0.5 font-medium",
                      node.weight === "high"
                        ? "bg-red-500/10 text-red-600 dark:text-red-400"
                        : node.weight === "mid"
                          ? "bg-amber-500/10 text-amber-600 dark:text-amber-400"
                          : "bg-muted text-muted-foreground",
                    )}
                  >
                    {node.weight === "high" ? "高频" : node.weight === "mid" ? "中频" : "低频"}
                  </span>
                </div>
              )}
            </div>
          )}

          {/* ── 理解模式字段 ── */}
          {node.essence && (
            <Section icon={<BookOpen className="h-4 w-4 text-teal-500" />} title="本质">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.essence}</p>
            </Section>
          )}

          {node.why && (
            <Section icon={<HelpCircle className="h-4 w-4 text-amber-500" />} title="为什么">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.why}</p>
            </Section>
          )}

          {node.analogy && (
            <Section icon={<Lightbulb className="h-4 w-4 text-amber-500" />} title="类比">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.analogy}</p>
            </Section>
          )}

          {node.connection && (
            <Section icon={<GitFork className="h-4 w-4 text-primary" />} title="联系与对比">
              <p className="text-sm text-foreground/80 leading-relaxed">{node.connection}</p>
            </Section>
          )}

          {/* ── 应试模式字段 ── */}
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
            <Section icon={<FileText className="h-4 w-4 text-emerald-500" />} title="真题考察">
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
