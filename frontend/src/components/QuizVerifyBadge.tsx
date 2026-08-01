"use client";

/**
 * 题目内容核验组件 —「存疑上报 + 核验状态」闭环
 *
 * 教师视角的红线补充: AI 生成题目默认 UNVERIFIED,学生可:
 * - 发现错误 → 存疑上报(原因落库,状态 → NEEDS_REVIEW)
 * - 对照原文核实 → 标记已核实(状态 → PASSED)
 * - 确认题目有误 → 标记有误(状态 → FAILED)
 * - 撤销误报 → 回到 UNVERIFIED
 */

import { useState } from "react";
import { Button } from "@/components/ui/button";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { toast } from "sonner";
import { cn } from "@/lib/utils";
import { reportQuizIssue, setQuizVerifyStatus } from "@/lib/api";

const STATUS_META: Record<string, { label: string; className: string }> = {
  NEEDS_REVIEW: {
    label: "存疑",
    className: "bg-amber-500/10 text-amber-700 dark:text-amber-400 border-amber-200 dark:border-amber-500/20",
  },
  PASSED: {
    label: "已核实",
    className: "bg-emerald-500/10 text-emerald-700 dark:text-emerald-400 border-emerald-200 dark:border-emerald-500/20",
  },
  FAILED: {
    label: "有误",
    className: "bg-red-500/10 text-red-600 dark:text-red-400 border-red-200 dark:border-red-500/20",
  },
};

interface Props {
  quizId: number;
  verifyStatus?: string;
  verifyReason?: string;
  /** 状态变更后通知父组件同步更新 */
  onStatusChange?: (status: string, reason?: string) => void;
  /** 仅显示徽章,隐藏操作按钮(如答题中) */
  readOnly?: boolean;
}

export function QuizVerifyBadge({ quizId, verifyStatus, verifyReason, onStatusChange, readOnly = false }: Props) {
  const [reportOpen, setReportOpen] = useState(false);
  const [reasonText, setReasonText] = useState("");
  const [saving, setSaving] = useState(false);

  const meta = verifyStatus ? STATUS_META[verifyStatus] : null;

  const submitReport = async () => {
    const reason = reasonText.trim();
    if (!reason) return;
    setSaving(true);
    try {
      await reportQuizIssue(quizId, reason);
      toast.success("已提交存疑", { description: "建议对照原文核实,确认后标记为已核实" });
      onStatusChange?.("NEEDS_REVIEW", reason);
      setReportOpen(false);
      setReasonText("");
    } catch (e) {
      toast.error("提交失败", { description: e instanceof Error ? e.message : "请稍后重试" });
    } finally {
      setSaving(false);
    }
  };

  const verify = async (status: string, note?: string, successMsg = "已标记") => {
    setSaving(true);
    try {
      await setQuizVerifyStatus(quizId, status, note);
      toast.success(successMsg);
      onStatusChange?.(status, note);
    } catch (e) {
      toast.error("操作失败", { description: e instanceof Error ? e.message : "请稍后重试" });
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="flex flex-wrap items-center gap-1.5">
      {meta && (
        <span
          className={cn(
            "inline-flex items-center gap-1 rounded-full border px-1.5 py-0.5 text-[10px] font-medium",
            meta.className,
          )}
          title={verifyReason ? `${meta.label}: ${verifyReason}` : meta.label}
        >
          {meta.label}
          {verifyReason && <span className="max-w-[180px] truncate opacity-70">· {verifyReason}</span>}
        </span>
      )}

      {!readOnly && !saving && (
        <>
          {verifyStatus !== "NEEDS_REVIEW" && (
            <Button
              variant="ghost"
              size="sm"
              className="h-6 rounded-full px-2 text-[10px] text-muted-foreground hover:text-amber-600 hover:bg-amber-500/10"
              onClick={() => setReportOpen(true)}
            >
              存疑上报
            </Button>
          )}
          {verifyStatus === "NEEDS_REVIEW" && (
            <>
              <Button
                variant="ghost"
                size="sm"
                className="h-6 rounded-full px-2 text-[10px] text-muted-foreground hover:text-emerald-600 hover:bg-emerald-500/10"
                onClick={() => verify("PASSED", verifyReason, "已核实,题目无误")}
              >
                已核实
              </Button>
              <Button
                variant="ghost"
                size="sm"
                className="h-6 rounded-full px-2 text-[10px] text-muted-foreground hover:text-red-600 hover:bg-red-500/10"
                onClick={() => verify("FAILED", verifyReason, "已标记有误,建议编辑或删除此题")}
              >
                确认有误
              </Button>
            </>
          )}
          {(verifyStatus === "PASSED" || verifyStatus === "FAILED") && (
            <Button
              variant="ghost"
              size="sm"
              className="h-6 rounded-full px-2 text-[10px] text-muted-foreground hover:text-foreground"
              onClick={() => verify("UNVERIFIED", undefined, "已撤销核验标记")}
            >
              撤销
            </Button>
          )}
        </>
      )}

      <AlertDialog open={reportOpen} onOpenChange={(open) => { if (!open) { setReportOpen(false); setReasonText(""); } }}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>存疑上报</AlertDialogTitle>
            <AlertDialogDescription>
              这道题可能有问题(答案/解析/选项与原文不符等)。请简要说明原因,便于你之后对照原文核实。
            </AlertDialogDescription>
          </AlertDialogHeader>
          <textarea
            value={reasonText}
            onChange={(e) => setReasonText(e.target.value)}
            maxLength={200}
            placeholder="例如: 解析与原文不符,文档中该条件的限定范围不同"
            className="w-full min-h-[80px] rounded-lg border border-border/50 bg-background px-2.5 py-2 text-sm outline-none focus:border-primary/50"
          />
          <AlertDialogFooter>
            <AlertDialogCancel>取消</AlertDialogCancel>
            <AlertDialogAction disabled={!reasonText.trim() || saving} onClick={submitReport}>
              {saving ? "提交中…" : "提交"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
