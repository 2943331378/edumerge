/**
 * 本地轻量分析 — D6 埋点
 *
 * 设计原则:
 * - 零外部依赖，数据仅存 localStorage
 * - 不跟踪个人身份信息，仅记录事件类型 + 时间戳
 * - 用户可在看板中查看自己的使用数据
 */

const STORAGE_KEY = "edumerge_analytics";
const MAX_EVENTS = 500;

export type AnalyticsEvent =
  | { type: "upload_document"; fileName: string; fileType?: string }
  | { type: "processing_complete"; durationMs: number }
  | { type: "generate_note"; docId: number }
  | { type: "generate_flashcard"; docId: number; cardCount?: number }
  | { type: "generate_quiz"; docId: number; questionCount?: number }
  | { type: "review_flashcard"; docId: number; quality: number }
  | { type: "complete_quiz"; docId: number; score: number; total: number }
  | { type: "cta_click"; action: string }
  | { type: "step_view"; step: number }
  | { type: "first_success"; durationMs: number }
  | { type: "chat_message"; docId?: number };

interface AnalyticsEntry {
  ts: string; // ISO timestamp
  event: AnalyticsEvent;
}

function load(): AnalyticsEntry[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? JSON.parse(raw) : [];
  } catch {
    return [];
  }
}

function save(entries: AnalyticsEntry[]) {
  try {
    // 保留最近 N 条，避免无限增长
    const trimmed = entries.slice(-MAX_EVENTS);
    localStorage.setItem(STORAGE_KEY, JSON.stringify(trimmed));
  } catch { /* ignore quota errors */ }
}

/** 记录一条分析事件 */
export function track(event: AnalyticsEvent) {
  const entries = load();
  entries.push({ ts: new Date().toISOString(), event });
  save(entries);
}

/** 获取所有事件 */
export function getEvents(): AnalyticsEntry[] {
  return load();
}

/** 获取摘要统计 */
export function getSummary() {
  const events = load();
  let totalUploads = 0;
  let totalGenerations = 0;
  let totalReviews = 0;
  let totalQuizzes = 0;
  let totalChats = 0;
  let firstSuccessTime: number | null = null;
  const stepViews: Record<number, number> = {};
  const ctaClicks: Record<string, number> = {};
  const dailyActivity: Record<string, number> = {};

  for (const entry of events) {
    const day = entry.ts.slice(0, 10);
    dailyActivity[day] = (dailyActivity[day] || 0) + 1;

    switch (entry.event.type) {
      case "upload_document":
        totalUploads++;
        break;
      case "generate_note":
      case "generate_flashcard":
      case "generate_quiz":
        totalGenerations++;
        break;
      case "review_flashcard":
        totalReviews++;
        break;
      case "complete_quiz":
        totalQuizzes++;
        break;
      case "chat_message":
        totalChats++;
        break;
      case "first_success":
        firstSuccessTime = entry.event.durationMs;
        break;
      case "step_view":
        stepViews[entry.event.step] = (stepViews[entry.event.step] || 0) + 1;
        break;
      case "cta_click":
        ctaClicks[entry.event.action] = (ctaClicks[entry.event.action] || 0) + 1;
        break;
    }
  }

  return {
    totalEvents: events.length,
    totalUploads,
    totalGenerations,
    totalReviews,
    totalQuizzes,
    totalChats,
    firstSuccessTime,
    stepViews,
    ctaClicks,
    dailyActivity,
    firstEvent: events[0]?.ts ?? null,
    lastEvent: events[events.length - 1]?.ts ?? null,
  };
}

/** 清除所有分析数据 */
export function clearAnalytics() {
  localStorage.removeItem(STORAGE_KEY);
}
