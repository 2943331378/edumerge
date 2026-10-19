/** React Query key 工厂 — 统一 key，避免手写字符串漂移 */
export const queryKeys = {
  sessions: ["sessions"] as const,
  notificationUnread: ["notifications", "unread"] as const,
  notifications: (limit = 20) => ["notifications", "list", limit] as const,
  learnerDashboard: ["learner-dashboard"] as const,
  decks: (type: string, docId?: number | null, subjectId?: number | null) =>
    ["decks", type, docId ?? null, subjectId ?? null] as const,
  quizOverview: (docId?: number | null, subjectId?: number | null) =>
    ["decks", "QUIZ", "overview", docId ?? null, subjectId ?? null] as const,
};
