import { request, type OutlineSection } from "@/lib/api";

/**
 * 引用来源（source）相关的纯工具 —— 深链 URL、参数校验、章节定位、错误分类。
 * 与 React 无关，便于单测；网络调用只封装已有 request()，不新增 api.ts 导出。
 */

export const SOURCE_PATH = "/source";

// 上传链路使用无连字符的 32 位 UUID；兼容早期标准 36 位形式。
const UUID_RE = /^(?:[0-9a-f]{32}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;
const CHUNK_PARAM_RE = /^\d+$/;

export interface SourceTarget {
  documentId: string;
  chunkIndex: number;
}

/** 后端 DocumentChunk 实体的 JSON 视图（camelCase，见 entity/DocumentChunk.java） */
export interface SourceChunk {
  id?: number;
  documentId?: number;
  chunkIndex: number;
  content: string;
  tokenCount?: number | null;
  embeddingStatus?: string | null;
}

/** 检索降级标记（后端 RetrievalMeta.MODE_LEXICAL_FALLBACK）。带此标记的 score 不可作相关度展示 */
export const LEXICAL_FALLBACK_MODE = "lexical_fallback";

export function isValidDocumentUuid(value: unknown): value is string {
  return typeof value === "string" && UUID_RE.test(value);
}

/** 段落索引必须是非负安全整数；null/undefined/NaN/小数/负数一律视为非法，不默认 0 */
export function isValidChunkIndex(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

/** 构造稳定深链；参数非法返回 null（调用方降级为非链接控件） */
export function buildSourceHref(documentId: unknown, chunkIndex: unknown): string | null {
  if (!isValidDocumentUuid(documentId) || !isValidChunkIndex(chunkIndex)) return null;
  return `${SOURCE_PATH}?documentId=${encodeURIComponent(documentId)}&chunk=${chunkIndex}`;
}

export type ParsedSourceParams =
  | { ok: true; target: SourceTarget }
  | { ok: false; reason: "missing-document" | "invalid-document" | "invalid-chunk" };

/** 解析 URL 查询参数；chunk 只接受纯数字串 */
export function parseSourceParams(params: {
  documentId?: string | null;
  chunk?: string | null;
}): ParsedSourceParams {
  const documentId = params.documentId ?? "";
  if (!documentId) return { ok: false, reason: "missing-document" };
  if (!isValidDocumentUuid(documentId)) return { ok: false, reason: "invalid-document" };
  const rawChunk = params.chunk ?? "";
  if (!CHUNK_PARAM_RE.test(rawChunk)) return { ok: false, reason: "invalid-chunk" };
  const chunkIndex = Number(rawChunk);
  if (!isValidChunkIndex(chunkIndex)) return { ok: false, reason: "invalid-chunk" };
  return { ok: true, target: { documentId: documentId.toLowerCase(), chunkIndex } };
}

/** 检索结果的 score 是否可信（降级路径的 score 只是排序占位值） */
export function hasTrustworthyScore(source: { score: number; retrievalMode?: string | null }): boolean {
  return source.retrievalMode !== LEXICAL_FALLBACK_MODE && Number.isFinite(source.score);
}

/** 用 session 列表把文档 UUID 解析为数值 docId；无匹配返回 null */
export function resolveDocId(
  sessions: ReadonlyArray<{ docId: number; docUuid: string | null }>,
  documentId: string,
): number | null {
  const wanted = documentId.toLowerCase();
  const hit = sessions.find((s) => s.docUuid != null && s.docUuid.toLowerCase() === wanted);
  return hit ? hit.docId : null;
}

/** 按 chunkIndex 精确查找切片；不存在返回 null */
export function findChunk(chunks: ReadonlyArray<SourceChunk>, chunkIndex: number): SourceChunk | null {
  return chunks.find((c) => c.chunkIndex === chunkIndex) ?? null;
}

export interface SectionLocation {
  /** 从根到目标章节的标题路径 */
  titles: string[];
  section: OutlineSection;
}

function sectionContains(section: OutlineSection, chunk: number): boolean {
  const { startChunk, endChunk } = section;
  return (
    typeof startChunk === "number" &&
    typeof endChunk === "number" &&
    Number.isFinite(startChunk) &&
    Number.isFinite(endChunk) &&
    startChunk <= chunk &&
    chunk <= endChunk // 大纲区间为闭区间（见 AiOutlineGenerator 提示词）
  );
}

/** 找包含 chunk 的最深章节（同深度取先出现者）；无匹配返回 null */
export function locateSection(
  sections: ReadonlyArray<OutlineSection> | undefined,
  chunk: number,
): SectionLocation | null {
  const walk = (nodes: ReadonlyArray<OutlineSection>, trail: string[]): SectionLocation | null => {
    let best: SectionLocation | null = null;
    for (const node of nodes) {
      const path = [...trail, node.title];
      const own = sectionContains(node, chunk) ? { titles: path, section: node } : null;
      const deeper = walk(node.children ?? [], path);
      // 子孙比自身更深，优先子孙
      const candidate = deeper ?? own;
      if (candidate && (!best || candidate.titles.length > best.titles.length)) best = candidate;
    }
    return best;
  };
  return walk(sections ?? [], []);
}

/** 拉取文档全部切片（只读，不触发 AI 生成） */
export function fetchDocumentChunks(docId: number): Promise<SourceChunk[]> {
  return request<SourceChunk[]>(`/documents/${docId}/chunks`);
}

export type SourceErrorKind = "forbidden" | "network";

/**
 * 区分权限与网络失败：request() 把后端 message 直接抛出，
 * 403 为「无权访问此文档」，401 刷新失败为「登录已过期」。其余一律视为可重试的网络/服务错误。
 */
export function classifySourceError(error: unknown): { kind: SourceErrorKind; message: string } {
  const message = error instanceof Error ? error.message : "";
  if (/无权|登录已过期|HTTP 403|HTTP 401/.test(message)) {
    return { kind: "forbidden", message: message || "无权访问该来源" };
  }
  return { kind: "network", message: message || "网络异常，请检查连接后重试" };
}

/** 大纲未生成（非故障）与大纲加载失败要区分 */
export function isOutlineMissingError(error: unknown): boolean {
  return error instanceof Error && error.message.includes("尚未生成");
}
