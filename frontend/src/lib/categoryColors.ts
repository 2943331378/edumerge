/**
 * 类目色板单一真相源（审计 F2-014）。
 * 此前文件夹 10 色、学科 6 色（列表）vs 10 色（详情）、文件类型 hex+Tailwind 双实现
 * 各自硬编码且互不一致；统一收敛到本文件。
 */

/** 预定义文件夹颜色 */
export const FOLDER_COLORS = [
  "#6366f1", // indigo
  "#f43f5e", // rose
  "#10b981", // emerald
  "#f59e0b", // amber
  "#3b82f6", // blue
  "#8b5cf6", // violet
  "#ec4899", // pink
  "#14b8a6", // teal
  "#f97316", // orange
  "#64748b", // slate
];

/** 学科空间标识色 — 列表页与详情页共用 */
export const SUBJECT_COLORS = [
  "#c2410c", "#0f766e", "#1d4ed8", "#7c3aed", "#be123c",
  "#a16207", "#15803d", "#0e7490", "#9333ea", "#475569",
];

/** 文件类型色（hex 单一实现；数值对应 DESIGN.md: PDF=red-400 Excel/CSV=emerald-400 PPT=orange-400 MD=sky-400） */
export const FILE_TYPE_COLORS: Record<string, string> = {
  pdf: "#f87171",
  xlsx: "#34d399",
  csv: "#34d399",
  pptx: "#fb923c",
  ppt: "#fb923c",
  md: "#38bdf8",
};

/** 取文件类型色；未登记类型返回 undefined，调用方回退 muted */
export function fileTypeColor(fileType?: string | null): string | undefined {
  return fileType ? FILE_TYPE_COLORS[fileType.toLowerCase()] : undefined;
}
