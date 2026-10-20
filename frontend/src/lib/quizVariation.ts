/**
 * 错题变式（B4）前端请求封装
 *
 * 与 api.ts 的 generateQuizzes 独立：变式模式只传 docId + errorQuizIds，
 * 章节/会话/UUID 由服务端从真实数据读取，客户端不参与可信字段的组装。
 */

import type { QuizItem } from "@/lib/api";
import { request } from "@/lib/api";

/** 变式生成超时（与后端 LLM 批次上限对齐；带外部 signal 时由调用方的生成生命周期控制） */
export const VARIATION_TIMEOUT_MS = 290_000;

/** 单次变式最多种子题数（与后端 QuizService.VARIATION_MAX_SEEDS 一致） */
export const MAX_VARIATION_SEEDS = 5;

/** 服务端返回的题目带 deckId（QuizResponse） */
export type VariationQuizItem = QuizItem & { deckId?: number | null };

export interface GenerateVariationParams {
  docId: number;
  /** 种子错题 quizId（1~5 道）；省略则由服务端自动选择 */
  errorQuizIds?: number[];
  signal?: AbortSignal;
}

export function buildVariationBody({ docId, errorQuizIds }: Omit<GenerateVariationParams, "signal">): Record<string, unknown> {
  const body: Record<string, unknown> = {
    docId: String(docId),
    variateFromErrors: true,
  };
  if (errorQuizIds) body.errorQuizIds = errorQuizIds;
  return body;
}

/** 生成错题变式题：成功返回新题列表（同属一个 QUIZ 卡组） */
export async function generateQuizVariations(params: GenerateVariationParams): Promise<VariationQuizItem[]> {
  return request<VariationQuizItem[]>("/quizzes/generate", {
    method: "POST",
    body: JSON.stringify(buildVariationBody(params)),
    signal: params.signal,
  }, VARIATION_TIMEOUT_MS);
}

/** 从变式结果中取出目标卡组 ID（批次内题目共享同一卡组） */
export function variationDeckId(items: VariationQuizItem[]): number | null {
  const id = items.find((q) => typeof q.deckId === "number")?.deckId;
  return typeof id === "number" ? id : null;
}
