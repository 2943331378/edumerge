import { request } from "@/lib/api";

/**
 * A2 记忆透明：记忆来源的类型、跳转与查询。
 * 与后端 LearnerMemoryService.parseEvidence 白名单保持一致（仅这三个主键可解析为来源）。
 */

export type MemorySourceType = "QUIZ_ATTEMPT" | "FLASHCARD" | "CHAT_HISTORY";
export type MemorySourceStatus = "AVAILABLE" | "SOURCE_DELETED" | "NO_SOURCE";

export interface MemorySourceItem {
  prompt?: string | null;
  answer?: string | null;
  reference?: string | null;
  note?: string | null;
}

export interface MemorySourceResponse {
  memoryId: number;
  sourceType: MemorySourceType | null;
  status: MemorySourceStatus;
  summary?: string | null;
  sourceCreatedAt?: string | null;
  docId?: number | null;
  items: MemorySourceItem[];
}

const EVIDENCE_KEY_TO_TYPE: Record<string, MemorySourceType> = {
  quizAttemptId: "QUIZ_ATTEMPT",
  flashcardId: "FLASHCARD",
  chatHistoryId: "CHAT_HISTORY",
};

export const SOURCE_TYPE_LABELS: Record<MemorySourceType, string> = {
  QUIZ_ATTEMPT: "测验",
  FLASHCARD: "闪卡",
  CHAT_HISTORY: "对话",
};

/** 来源类型 → 跳转的学习步骤（4 练卡片 / 5 做测验 / 6 学习日志） */
export const SOURCE_JUMP_STEP: Record<MemorySourceType, { step: number; label: string }> = {
  FLASHCARD: { step: 4, label: "练卡片" },
  QUIZ_ATTEMPT: { step: 5, label: "做测验" },
  CHAT_HISTORY: { step: 6, label: "学习日志" },
};

/**
 * 从 evidence 文本推断来源类型（与后端严格解析规则一致：恰好一个白名单主键，值为正整数）。
 * 无法识别返回 null —— 列表里不展示来源入口。
 */
export function evidenceSourceType(evidence?: string | null): MemorySourceType | null {
  if (!evidence) return null;
  const found: MemorySourceType[] = [];
  for (const seg of evidence.split(/[,，]/)) {
    const eq = seg.indexOf("=");
    if (eq <= 0) continue;
    const key = seg.slice(0, eq).trim();
    const value = seg.slice(eq + 1).trim();
    const type = EVIDENCE_KEY_TO_TYPE[key];
    if (!type) continue;
    if (!/^[1-9]\d{0,17}$/.test(value)) return null;
    found.push(type);
  }
  return found.length === 1 ? found[0] : null;
}

export function getMemorySource(memoryId: number): Promise<MemorySourceResponse> {
  return request<MemorySourceResponse>(`/chat/v2/memory/${memoryId}/source`);
}

/** 跳转到记忆来源所在文档的学习步骤（深链 /?doc=&step=） */
export function sourceJumpHref(docId: number, step: number): string {
  return `/?doc=${docId}&step=${step}`;
}

/** "2024-05-01T10:20:30" → "2024-05-01 10:20"（不经 Date，避免时区偏移） */
export function formatMemoryTime(iso?: string | null): string {
  if (!iso) return "";
  return iso.slice(0, 16).replace("T", " ");
}
