import { request } from "@/lib/api";

/** 与后端 TodayTaskService 的 suggested[].type 一一对应 */
export type TodaySuggestionType =
  | "DUE_CARDS"
  | "WRONG_QUESTIONS"
  | "UNPRACTICED_SECTION"
  | "NO_QUESTIONS_SECTION"
  | "UNPRACTICED_DOC"
  | "UNSTARTED_DOC";

export interface TodaySuggestion {
  type: TodaySuggestionType;
  docId: number;
  docName: string;
  step: number;
  /** 后端生成的站内相对路径（如 /?doc=1&step=5），已含 errorBook=1 等深链参数 */
  href: string;
  count: number;
  label: string;
  sectionId?: string | null;
}

/** GET /exam/today 响应（只取 UI 需要的字段） */
export interface TodayTasksResponse {
  dueCards: number;
  suggested: TodaySuggestion[];
  empty: boolean;
}

/** 今日唯一行动：flashcard 走就地回调（学习页 step 4），其余为真实站内链接 */
export type TodayAction =
  | { type: "flashcard"; docId: number; docName: string; dueCount: number; label: string }
  | {
      type: "link";
      kind: Exclude<TodaySuggestionType, "DUE_CARDS">;
      docId: number;
      docName: string;
      href: string;
      label: string;
    };

export function fetchTodayTasks(): Promise<TodayTasksResponse> {
  return request<TodayTasksResponse>("/exam/today");
}

/** 只接受站内相对路径，防止后端返回异常值造成开放跳转 */
function isSafeInternalHref(href: unknown): href is string {
  return typeof href === "string" && href.startsWith("/") && !href.startsWith("//");
}

/**
 * 把后端 suggested[0] 映射为展示用行动；不做任何再聚合或排序。
 * 无法安全映射（未知类型 / href 非法）时返回 null，卡片不渲染。
 */
export function toTodayAction(s: TodaySuggestion | null | undefined): TodayAction | null {
  if (!s) return null;
  if (s.type === "DUE_CARDS") {
    return { type: "flashcard", docId: s.docId, docName: s.docName, dueCount: s.count, label: s.label };
  }
  if (!isSafeInternalHref(s.href)) return null;
  switch (s.type) {
    case "WRONG_QUESTIONS":
    case "UNPRACTICED_SECTION":
    case "NO_QUESTIONS_SECTION":
    case "UNPRACTICED_DOC":
    case "UNSTARTED_DOC":
      return { type: "link", kind: s.type, docId: s.docId, docName: s.docName, href: s.href, label: s.label };
    default:
      return null;
  }
}
