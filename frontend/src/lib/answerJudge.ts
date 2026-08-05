"use client";

/**
 * 判分规则唯一来源 — 与后端 ExamSimulatorService.scoreOne / normalizeForCompare 保持一致。
 *
 * 规则约定（2026-08-05 统一，修复前后端判分不一致）:
 * - 填空: trim + 忽略大小写 + 删除全部空白与中英文标点
 * - 多选: 逗号分隔, 忽略顺序与空格
 * - 单选/判断: trim 后忽略大小写比较
 *
 * 修改此文件时，必须同步修改后端 normalizeForCompare 与 scoreOne，保持两端一致。
 */

/** 填空归一化: 删除全部空白 + 标点 + 忽略大小写（对齐后端 \p{P}\p{S}\s 规则） */
export function normalizeAnswer(s: string): string {
  return (s ?? "").trim().toLowerCase().replace(/[\p{P}\p{S}\s]/gu, "");
}

/** 填空题答案模糊匹配 */
export function isAnswerMatch(input: string | null | undefined, answer: string | null | undefined): boolean {
  return normalizeAnswer(input ?? "") === normalizeAnswer(answer ?? "");
}

/** 多选题答案匹配: 逗号分隔, 忽略顺序和空格 */
export function isMultiCorrect(correctAnswer: string, selected: string): boolean {
  const correct = (correctAnswer || "").split(",").map((s) => s.trim()).filter(Boolean).sort();
  const user = (selected || "").split(",").map((s) => s.trim()).filter(Boolean).sort();
  if (correct.length !== user.length) return false;
  return correct.every((c, i) => c === user[i]);
}

/** 单选/判断题: trim 后忽略大小写比较（对齐后端 equalsIgnoreCase + trim） */
export function isTextCorrect(selected: string | null | undefined, answer: string | null | undefined): boolean {
  return (selected ?? "").trim().toLowerCase() === (answer ?? "").trim().toLowerCase();
}

/** 统一判分入口（与后端 scoreOne 语义一致） */
export function isAnsweredCorrect(
  quizType: string | undefined,
  answer: string,
  selected: string | null | undefined,
): boolean {
  if (!answer || !selected) return false;
  if (quizType === "FILL_BLANK") return isAnswerMatch(selected, answer);
  if (quizType === "MULTI") return isMultiCorrect(answer, selected);
  return isTextCorrect(selected, answer);
}

/** 空答案判定: null/undefined/纯空白均视为未作答 */
export function isBlankAnswer(v: string | null | undefined): boolean {
  return !v || v.trim() === "";
}
