/**
 * API 抽象层 — 所有后端请求集中管理
 */

const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "/api";

export function getAuthHeaders(): Record<string, string> {
  // 认证凭证由 HttpOnly Cookie 自动携带；这里只保留内容类型。
  return { "Content-Type": "application/json" };
}

/** 用 HttpOnly refresh cookie 换取新 access cookie，成功返回 true */
let refreshPromise: Promise<boolean> | null = null;
async function tryRefreshToken(): Promise<boolean> {
  // 防止并发刷新：多个 401 同时触发时只发一次 refresh 请求
  if (refreshPromise) return refreshPromise;
  refreshPromise = (async () => {
    try {
      const res = await fetch(`${BASE}/auth/refresh`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        credentials: "same-origin",
        body: "{}",
      });
      const json = await res.json().catch(() => null);
      if (!res.ok || json?.code !== 0 || !json?.data?.user) return false;
      // 后端已轮换 HttpOnly cookie；只同步非敏感用户信息用于展示/记住登录。
      const useLocal = !!localStorage.getItem("edumerge_user");
      const store = useLocal ? localStorage : sessionStorage;
      store.setItem("edumerge_user", JSON.stringify(json.data.user));
      return true;
    } catch {
      return false;
    }
  })();
  try {
    return await refreshPromise;
  } finally {
    refreshPromise = null;
  }
}

let redirectingToLogin = false;
function clearAuthAndRedirect() {
  if (typeof window === "undefined" || redirectingToLogin) return;
  redirectingToLogin = true;
  localStorage.removeItem("edumerge_token");
  localStorage.removeItem("edumerge_refresh_token");
  localStorage.removeItem("edumerge_user");
  sessionStorage.removeItem("edumerge_token");
  sessionStorage.removeItem("edumerge_refresh_token");
  sessionStorage.removeItem("edumerge_user");
  // 整页跳转会抹掉 toast，改用标记在登录页落地后提示（用户需要知道"为什么被登出"）
  try { sessionStorage.setItem("edumerge_auth_expired", "1"); } catch { /* storage 不可用时静默 */ }

  const goLogin = () => { window.location.href = "/login"; };
  // Cookie 是 HttpOnly，JS 无法删除；让后端清 Cookie 后再跳登录页，避免代理看到旧 Cookie 又弹回首页。
  void logoutApi().finally(goLogin);
  setTimeout(goLogin, 1500);
}

/**
 * 服务端登出 — 拉黑当前 access/refresh token（后端 /auth/logout 黑名单）。
 * best-effort：失败不阻断本地登出（本地清理总是执行）。
 */
export async function logoutApi(): Promise<void> {
  try {
    await fetch(`${BASE}/auth/logout`, {
      method: "POST",
      headers: getAuthHeaders(),
      credentials: "same-origin",
      body: "{}",
      signal: typeof AbortSignal !== "undefined" && "timeout" in AbortSignal
        ? AbortSignal.timeout(3000)
        : undefined,
    });
  } catch {
    // 本地清理兜底，网络失败不阻断登出
  }
}

/**
 * API 错误（携带业务码与结构化数据）。
 *
 * <p>为什么需要它：配额/付费墙的响应是 {@code HTTP 402 + code 40201 + data.reason}，
 * 但 {@code request()} 原先只抛 {@code new Error(message)}，把 code 与 data 丢了——
 * 前端因此无法区分「额度用完」（可引导升级）和「操作失败」（只该提示重试）。
 */
export class ApiError extends Error {
  readonly code: number;
  readonly data?: Record<string, unknown>;

  constructor(message: string, code: number, data?: Record<string, unknown>) {
    super(message);
    this.name = "ApiError";
    this.code = code;
    this.data = data;
  }

  /** 配额 / 能力墙拒绝 */
  get isQuotaExceeded(): boolean {
    return this.code === 40201;
  }

  /** QUOTA_EXHAUSTED | FEATURE_LOCKED | COST_CAP */
  get quotaReason(): string | undefined {
    const reason = this.data?.reason;
    return typeof reason === "string" ? reason : undefined;
  }
}

/** 配额墙事件：由 QuotaPaywall 监听，让任意入口撞墙都弹同一个升级引导 */
export const QUOTA_EXCEEDED_EVENT = "edumerge:quota-exceeded";

function notifyQuotaExceeded(err: ApiError) {
  if (!err.isQuotaExceeded || typeof window === "undefined") {
    return;
  }
  window.dispatchEvent(new CustomEvent(QUOTA_EXCEEDED_EVENT, { detail: err.data ?? {} }));
}

/** 流式接口非 2xx 时解析后端 message（业务异常已改为 4xx 且 body 仍为 {code,message,data}） */
async function streamError(res: Response): Promise<Error> {
  let message = `HTTP ${res.status}`;
  try {
    const json = JSON.parse(await res.text());
    if (json?.message) message = json.message;
    // 流式接口走裸 fetch，不经过 request()——配额墙事件必须在这里补发，
    // 否则讲解/笔记/幻灯片/对话这些 SSE 入口撞额度只会弹一句 toast，没有升级出口
    if (json?.code != null && Number(json.code) === 40201) {
      const err = new ApiError(message, 40201, json.data ?? undefined);
      notifyQuotaExceeded(err);
      return err;
    }
  } catch {
    // 非 JSON 响应（如网关错误页）保持状态码提示
  }
  return new Error(message);
}

/**
 * 统一请求封装。
 * @param timeoutMs 超时（毫秒，默认 30s）。后端同步执行 LLM 的慢接口
 *                  （知识图谱/思维导图/笔记生成等）必须显式放大，否则会被超时取消。
 *                  调用方传了 signal 时不叠加超时，由调用方自行控制。
 */
export async function request<T>(url: string, options?: RequestInit, timeoutMs = 30_000): Promise<T> {
  const hasExternalSignal = !!options?.signal;
  const controller = new AbortController();
  const timeoutId = hasExternalSignal ? undefined : setTimeout(
    () => controller.abort(new DOMException(
      `请求超时（${Math.round(timeoutMs / 1000)} 秒），任务可能仍在后台执行，请稍后重试`,
      "TimeoutError")),
    timeoutMs);
  const signal = hasExternalSignal ? options!.signal : controller.signal;
  try {
    const res = await fetch(`${BASE}${url}`, {
      headers: getAuthHeaders(),
      credentials: "same-origin",
      ...options,
      signal,
    });
    if (res.status === 401) {
      const refreshed = await tryRefreshToken();
      if (refreshed) {
        // 用新 token 重试原请求
        const retryRes = await fetch(`${BASE}${url}`, {
          headers: getAuthHeaders(),
          credentials: "same-origin",
          ...options,
          signal,
        });
        const retryJson = await retryRes.json().catch(() => null);
        if (!retryRes.ok) {
          clearAuthAndRedirect();
          throw new Error(retryJson?.message ?? `HTTP ${retryRes.status}`);
        }
        if (retryJson?.code !== 0) throw new Error(retryJson?.message ?? "请求失败");
        return retryJson.data as T;
      }
      clearAuthAndRedirect();
      throw new Error("登录已过期，请重新登录");
    }
    const json = await res.json().catch(() => null);
    if (!res.ok) {
      const msg = json?.message ?? `HTTP ${res.status}`;
      // 402/40201 等业务错误保留 code 与 data，供上层渲染付费墙而非"操作失败"
      if (json?.code != null) {
        const err = new ApiError(msg, Number(json.code), json.data ?? undefined);
        // 全局事件：任何调用点撞到配额墙都会自动弹付费墙，无需逐个 catch 处接入
        notifyQuotaExceeded(err);
        throw err;
      }
      throw new Error(msg);
    }
    if (json?.code !== 0) throw new ApiError(json?.message ?? "请求失败", Number(json?.code ?? -1), json?.data ?? undefined);
    return json.data as T;
  } finally {
    if (timeoutId) clearTimeout(timeoutId);
  }
}

/**
 * 带 token 刷新的裸 fetch — 用于 SSE 流/长任务(不能走 request() 的 30s 超时)。
 * 401 → 刷新 → 用新 token 重放一次; 刷新失败返回原 401 Response 由调用方处理。
 */
export async function fetchWithTokenRefresh(url: string, init?: RequestInit): Promise<Response> {
  let res = await fetch(url, { credentials: "same-origin", ...init });
  if (res.status === 401) {
    const refreshed = await tryRefreshToken();
    if (refreshed) {
      res = await fetch(url, { credentials: "same-origin", ...init });
    }
  }
  return res;
}

// ===== 对话会话 (Conversation) =====

export interface ConversationRecord {
  id: number;
  sessionId: string;
  title: string;
  createdAt: string;
}

export async function listConversations(docId?: number, subjectId?: number): Promise<ConversationRecord[]> {
  const params = new URLSearchParams();
  if (docId != null) params.set("docId", String(docId));
  if (subjectId != null) params.set("subjectId", String(subjectId));
  const qs = params.toString();
  return request<ConversationRecord[]>(`/conversations${qs ? `?${qs}` : ""}`);
}

export async function renameConversation(sessionId: string, title: string): Promise<void> {
  return request<void>(`/conversations/${encodeURIComponent(sessionId)}`, { method: "PUT", body: JSON.stringify({ title }) });
}

export async function deleteConversation(sessionId: string): Promise<void> {
  return request<void>(`/conversations/${encodeURIComponent(sessionId)}`, { method: "DELETE" });
}

// ===== 导师上下文 (Tutor Context) =====

export interface ChatContext {
  docName: string;
  dueCardsCount: number;
  topWeaknesses: { deckName: string; accuracyRate: number }[];
  currentSections: string[];
  proactiveSuggestion?: string;
}

export async function getChatContext(docId: number): Promise<ChatContext> {
  return request<ChatContext>(`/chat/v2/context?docId=${docId}`);
}

// ===== Phase 3: 长期记忆 (Learner Memory) =====

export interface MemoryEntry {
  id: number;
  kind: string;
  content: string;
  evidence?: string;
  docId?: number;
  createdAt: string;
}

export interface MemoryListResponse {
  memories: MemoryEntry[];
  preferences: Record<string, string>;
}

export async function getMemoryList(docId?: number): Promise<MemoryListResponse> {
  const params = docId ? `?docId=${docId}` : "";
  return request<MemoryListResponse>(`/chat/v2/memory${params}`);
}

export async function deleteMemory(id: number): Promise<void> {
  return request<void>(`/chat/v2/memory/${id}`, { method: "DELETE" });
}

export async function updatePreferences(prefs: Record<string, string>): Promise<void> {
  return request<void>(`/chat/v2/preferences`, {
    method: "PUT",
    body: JSON.stringify(prefs),
  });
}

// ===== 学习会话 (EduMerge Session) =====

export interface SessionRecord {
  id: number;
  docId: number;
  docUuid: string | null;
  title: string;
  status: string;
  fileName: string | null;
  fileType: string | null;
  docStatus: string | null;
  chunkCount: number | null;
  vectorCount: number | null;
  pageCount: number | null;
  folderId: number | null;
  archived?: number;
  createdAt: string;
}

export async function listSessions(): Promise<SessionRecord[]> {
  return request<SessionRecord[]>("/sessions");
}

export async function deleteSession(id: number): Promise<void> {
  return request<void>(`/sessions/${id}`, { method: "DELETE" });
}

// ===== 文档 =====

export interface DocRecord {
  id: number;
  filePath: string;
  fileName: string;
  fileSize: number;
  fileType: string;
  status: string;
  statusMessage?: string;
  chunkCount: number;
  vectorCount: number;
  archived?: number;
  sourceType?: string; // UPLOAD / OFFICIAL / AI_GENERATED
  visibility?: string; // PRIVATE / PUBLIC_PENDING / PUBLIC / REJECTED
  yearLabel?: string;
  category?: string;
  ownerName?: string;
}

export async function listDocuments(): Promise<DocRecord[]> {
  return request<DocRecord[]>("/documents");
}

export async function toggleArchiveDocument(id: number): Promise<boolean> {
  return request<boolean>(`/documents/${id}/archive`, { method: "PUT" });
}

export interface UploadResult {
  documentId: string;
  sessionId: number;
  fileName: string;
  size: number;
  status: string;
}

export async function deleteDocument(id: number): Promise<void> {
  return request<void>(`/documents/${id}`, { method: "DELETE" });
}

export async function retryDocument(id: number): Promise<void> {
  return request<void>(`/documents/${id}/retry`, { method: "POST" });
}

export async function renameDocument(id: number, title: string): Promise<void> {
  return request<void>(`/documents/${id}`, { method: "PUT", body: JSON.stringify({ title }) });
}

// ===== 文档大纲 (Document Outline) =====

export interface OutlineSection {
  id: string;
  title: string;
  level: number;
  startChunk?: number;
  endChunk?: number;
  weight?: "high" | "medium" | "low";
  difficulty?: "easy" | "medium" | "hard";
  learningObjectives?: string[];
  keyConcepts?: string[];
  pitfalls?: string;
  children: OutlineSection[];
}

export interface OutlineData {
  docType: string;
  docTypeLabel: string;
  totalChunks: number;
  title?: string;
  summary?: string;
  prerequisites?: string[];
  sections: OutlineSection[];
}

export interface DocumentOutline {
  id: number;
  docId: number;
  docType: string;
  docTypeLabel: string;
  outline: OutlineData;
  version: number;
  createdAt: string;
}

export async function getDocumentOutline(docId: number): Promise<DocumentOutline> {
  return request<DocumentOutline>(`/documents/${docId}/outline`);
}

export async function updateDocumentOutline(docId: number, outline: OutlineData): Promise<DocumentOutline> {
  return request<DocumentOutline>(`/documents/${docId}/outline`, {
    method: "PUT",
    body: JSON.stringify(outline),
  });
}

export async function regenerateDocumentOutline(docId: number): Promise<DocumentOutline> {
  return request<DocumentOutline>(`/documents/${docId}/outline/regenerate`, {
    method: "POST",
  });
}

function uploadWithToken(
  file: File,
  onProgress?: (percent: number) => void,
  signal?: AbortSignal,
): Promise<UploadResult> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    const formData = new FormData();
    formData.append("file", file);

    // 外部取消：AbortSignal → xhr.abort()（上传中可随时取消，大文件不再只能干等）
    const onAbort = () => xhr.abort();
    signal?.addEventListener("abort", onAbort);

    xhr.upload.addEventListener("progress", (e) => {
      if (e.lengthComputable && onProgress) {
        onProgress(Math.round((e.loaded / e.total) * 100));
      }
    });

    xhr.addEventListener("load", () => {
      signal?.removeEventListener("abort", onAbort);
      if (xhr.status >= 200 && xhr.status < 300) {
        try {
          const json = JSON.parse(xhr.responseText);
          if (json.code !== 0) reject(new Error(json.message ?? "上传失败"));
          else resolve(json.data);
        } catch {
          reject(new Error("响应解析失败"));
        }
      } else {
        try {
          const json = JSON.parse(xhr.responseText);
          const error = new Error(json.message ?? `HTTP ${xhr.status}`) as Error & { status?: number };
          error.status = xhr.status;
          reject(error);
        } catch {
          const error = new Error(`HTTP ${xhr.status}`) as Error & { status?: number };
          error.status = xhr.status;
          reject(error);
        }
      }
    });

    xhr.addEventListener("error", () => {
      signal?.removeEventListener("abort", onAbort);
      reject(new Error("网络错误"));
    });
    xhr.addEventListener("abort", () => {
      signal?.removeEventListener("abort", onAbort);
      reject(new DOMException("上传已取消", "AbortError"));
    });

    xhr.open("POST", `${BASE}/documents/upload`);
    xhr.withCredentials = true;
    xhr.send(formData);
  });
}

export async function uploadDocument(
  file: File,
  onProgress?: (percent: number) => void,
  signal?: AbortSignal,
): Promise<UploadResult> {
  // 已取消的 signal 直接短路（不发起请求）
  if (signal?.aborted) throw new DOMException("上传已取消", "AbortError");
  try {
    return await uploadWithToken(file, onProgress, signal);
  } catch (err: unknown) {
    if (err instanceof DOMException && err.name === "AbortError") throw err;
    // 401 → 尝试 refresh cookie 后重试一次
    const status = (err as { status?: number })?.status;
    const msg = err instanceof Error ? err.message : "";
    if (status === 401 || msg.includes("401")) {
      const refreshed = await tryRefreshToken();
      if (refreshed) {
        return uploadWithToken(file, onProgress, signal);
      }
      clearAuthAndRedirect();
    }
    throw err;
  }
}

// ===== 对话 =====

export interface SourceRef {
  index: number;
  documentId: string;   // 源文档 UUID — 数据可追溯性标识
  chunkIndex: number;   // 文档切片序号 — 精确到段落级溯源
  content: string;
  score: number;
}

export async function chatStream(message: string, documentId?: string, sessionId?: string, docId?: number, activityType?: string, contextHint?: string, signal?: AbortSignal, mode?: string, sectionId?: string, subjectId?: number): Promise<ReadableStream<Uint8Array>> {
  const body: Record<string, unknown> = { message };
  if (subjectId) {
    body.subjectId = subjectId;
  } else {
    if (documentId) body.documentId = documentId;
    if (docId != null) body.docId = docId;
    if (sectionId) body.sectionId = sectionId;
  }
  if (sessionId) body.sessionId = sessionId;
  if (activityType) body.activityType = activityType;
  if (contextHint) body.contextHint = contextHint;
  if (mode) body.mode = mode;
  const res = await fetch(`${BASE}/chat/stream`, {
    method: "POST",
    headers: getAuthHeaders(),
    body: JSON.stringify(body),
    signal,
  });
  if (!res.ok) {
    if (res.status === 401) {
      const refreshed = await tryRefreshToken();
      if (refreshed) {
        const retryRes = await fetch(`${BASE}/chat/stream`, {
          method: "POST",
          headers: getAuthHeaders(),
          body: JSON.stringify(body),
          signal,
        });
        if (retryRes.ok && retryRes.body) return retryRes.body;
        clearAuthAndRedirect();
        throw await streamError(retryRes);
      }
      clearAuthAndRedirect();
    }
    throw await streamError(res);
  }
  if (!res.body) throw new Error("服务器未返回数据流");
  return res.body;
}

export async function chatStreamV2(message: string, documentId?: string, sessionId?: string, docId?: number, activityType?: string, contextHint?: string, signal?: AbortSignal, mode?: string, sectionId?: string, subjectId?: number): Promise<ReadableStream<Uint8Array>> {
  const body: Record<string, unknown> = { message };
  if (subjectId) {
    body.subjectId = subjectId;
  } else {
    if (documentId) body.documentId = documentId;
    if (docId != null) body.docId = docId;
    if (sectionId) body.sectionId = sectionId;
  }
  if (sessionId) body.sessionId = sessionId;
  if (activityType) body.activityType = activityType;
  if (contextHint) body.contextHint = contextHint;
  if (mode) body.mode = mode;
  const url = `${BASE}/chat/v2/stream`;
  const res = await fetch(url, {
    method: "POST",
    headers: getAuthHeaders(),
    body: JSON.stringify(body),
    signal,
  });
  if (!res.ok) {
    if (res.status === 401) {
      const refreshed = await tryRefreshToken();
      if (refreshed) {
        const retryRes = await fetch(url, {
          method: "POST",
          headers: getAuthHeaders(),
          body: JSON.stringify(body),
          signal,
        });
        if (retryRes.ok && retryRes.body) return retryRes.body;
        clearAuthAndRedirect();
        throw await streamError(retryRes);
      }
      clearAuthAndRedirect();
    }
    throw await streamError(res);
  }
  if (!res.body) throw new Error("服务器未返回数据流");
  return res.body;
}

export async function confirmAction(actionId: string, signal?: AbortSignal): Promise<ReadableStream<Uint8Array>> {
  const url = `${BASE}/chat/v2/actions/confirm`;
  const res = await fetch(url, {
    method: "POST",
    headers: getAuthHeaders(),
    body: JSON.stringify({ actionId }),
    signal,
  });
  if (!res.ok) {
    if (res.status === 401) {
      const refreshed = await tryRefreshToken();
      if (refreshed) {
        const retryRes = await fetch(url, {
          method: "POST",
          headers: getAuthHeaders(),
          body: JSON.stringify({ actionId }),
          signal,
        });
        if (retryRes.ok && retryRes.body) return retryRes.body;
        clearAuthAndRedirect();
        throw await streamError(retryRes);
      }
      clearAuthAndRedirect();
    }
    throw await streamError(res);
  }
  if (!res.body) throw new Error("服务器未返回数据流");
  return res.body;
}

export async function chat(message: string, documentId?: string, sessionId?: string, docId?: number, activityType?: string, contextHint?: string): Promise<{ answer: string; sources: SourceRef[] }> {
  const body: Record<string, unknown> = { message };
  if (sessionId) body.sessionId = sessionId;
  if (documentId) body.documentId = documentId;
  if (docId != null) body.docId = docId;
  if (activityType) body.activityType = activityType;
  if (contextHint) body.contextHint = contextHint;
  return request<{ answer: string; sources: SourceRef[] }>("/rag/chat", {
    method: "POST",
    body: JSON.stringify(body),
  });
}

export interface ChatHistoryItem {
  id: number;
  query: string;
  response: string;
  createdAt: string;
}

export async function markChatHelpful(id: number, isHelpful: number, reason?: string): Promise<void> {
  return request<void>(`/rag/history/${id}/feedback`, {
    method: "PUT",
    body: JSON.stringify({ isHelpful, reason: reason || undefined }),
  });
}

export async function chatHistory(sessionId?: string): Promise<ChatHistoryItem[]> {
  const params = sessionId ? `?sessionId=${encodeURIComponent(sessionId)}` : "";
  return request<ChatHistoryItem[]>(`/rag/history${params}`);
}

// ===== 思维导图 (MindMap) =====

export interface MindMapRecord {
  deckId: number;
  docId: number;
  title: string;
  content: string;
  nodeData?: string;
  createdAt: string;
}

export async function getMindMap(docId: number, signal?: AbortSignal): Promise<MindMapRecord> {
  // 兼容旧接口：无导图时后端会同步生成（LLM），给足超时
  return request<MindMapRecord>(`/mindmap?docId=${docId}`, { signal }, 300_000);
}

export async function listMindMaps(docId?: number, subjectId?: number): Promise<MindMapRecord[]> {
  if (subjectId) return request<MindMapRecord[]>(`/mindmap/list?subjectId=${subjectId}`);
  return request<MindMapRecord[]>(`/mindmap/list?docId=${docId}`);
}

export async function getMindMapDetail(deckId: number): Promise<MindMapRecord> {
  return request<MindMapRecord>(`/mindmap/detail?deckId=${deckId}`);
}

export async function generateMindMap(docId: number, sectionContext?: string, startChunk?: number, endChunk?: number, signal?: AbortSignal, studyMode?: string, examTrack?: string): Promise<MindMapRecord> {
  const params = new URLSearchParams({ docId: String(docId) });
  if (sectionContext) params.set("sectionContext", sectionContext);
  if (startChunk != null) params.set("startChunk", String(startChunk));
  if (endChunk != null) params.set("endChunk", String(endChunk));
  if (studyMode) params.set("studyMode", studyMode);
  if (examTrack) params.set("examTrack", examTrack);
  return request<MindMapRecord>(`/mindmap/generate?${params}`, { method: "POST", signal }, 300_000);
}

/** XHR + SSE 流式请求，支持 401 token 刷新自动重试 */
function xhrSSE<T>(
  url: string,
  body: string | undefined,
  signal: AbortSignal | undefined,
  cbs: {
    onToken: (token: string) => void;
    onProgress?: (progress: number) => void;
    onDone: (data: T) => void;
    onError: (msg: string) => void;
  }
): void {
  function start(retry: boolean) {
    const xhr = new XMLHttpRequest();
    xhr.open("POST", url);
    xhr.setRequestHeader("Content-Type", "application/json");
    xhr.withCredentials = true;

    let processedLen = 0;
    let done = false;

    xhr.onprogress = () => {
      if (done) return;
      const text = xhr.responseText;
      const newPart = text.substring(processedLen);
      processedLen = text.length;
      for (const line of newPart.split("\n")) {
        if (!line.startsWith("data:")) continue;
        const data = line.slice(5).trim();
        if (data === "[DONE]") { done = true; return; }
        try {
          const json = JSON.parse(data);
          if (json.token) cbs.onToken(json.token);
          if (json.progress != null && cbs.onProgress) cbs.onProgress(json.progress);
          if (json.done) { done = true; cbs.onDone(json.done); return; }
          if (json.error) { done = true; cbs.onError(json.error); return; }
        } catch { /* 忽略非 JSON 行 */ }
      }
    };

    xhr.onload = async () => {
      if (done) return;
      if (xhr.status === 401 && retry) {
        const refreshed = await tryRefreshToken();
        if (refreshed) { start(false); return; }
        clearAuthAndRedirect();
      }
      if (xhr.status >= 400) {
        try {
          const json = JSON.parse(xhr.responseText);
          cbs.onError(json?.message ?? `HTTP ${xhr.status}`);
        } catch { cbs.onError(`HTTP ${xhr.status}`); }
        return;
      }
      if (!done) { done = true; cbs.onError("流式响应异常结束"); }
    };

    xhr.onerror = () => { if (!done) { done = true; cbs.onError("网络错误"); } };
    xhr.onabort = () => { done = true; };
    xhr.send(body);
    if (signal) {
      if (signal.aborted) xhr.abort();
      else signal.addEventListener("abort", () => xhr.abort(), { once: true });
    }
  }
  start(true);
}

/** 流式生成思维导图 — XHR + SSE（传 subjectId 时为学科级跨文档统一图谱） */
export function generateMindMapStream(
  docId: number | null,
  opts: {
    subjectId?: number;
    sectionContext?: string;
    startChunk?: number;
    endChunk?: number;
    examTrack?: string;
    signal?: AbortSignal;
    studyMode?: string;
    onToken: (token: string) => void;
    onProgress?: (progress: number) => void;
    onDone: (meta: MindMapRecord) => void;
    onError: (msg: string) => void;
  }
): void {
  const params = new URLSearchParams();
  if (opts.subjectId) params.set("subjectId", String(opts.subjectId));
  else params.set("docId", String(docId));
  if (opts.sectionContext) params.set("sectionContext", opts.sectionContext);
  if (opts.startChunk != null) params.set("startChunk", String(opts.startChunk));
  if (opts.endChunk != null) params.set("endChunk", String(opts.endChunk));
  if (opts.studyMode) params.set("studyMode", opts.studyMode);
  if (opts.examTrack) params.set("examTrack", opts.examTrack);
  xhrSSE(`${BASE}/mindmap/stream?${params}`, undefined, opts.signal, opts);
}

export async function deleteMindMap(deckId: number): Promise<void> {
  return request<void>(`/mindmap/${deckId}`, { method: "DELETE" });
}

// ===== 学习笔记 (StudyNote) =====

export interface StudyNoteRecord {
  id?: number;
  deckId: number;
  docId: number;
  title: string;
  content: string;
  sourceSummary?: string;
  requirements?: string;
  createdAt: string;
}

export async function getStudyNote(docId: number): Promise<StudyNoteRecord> {
  return request<StudyNoteRecord>(`/notes?docId=${docId}`);
}

export async function listNoteHistory(docId?: number, subjectId?: number): Promise<StudyNoteRecord[]> {
  if (subjectId) return request<StudyNoteRecord[]>(`/notes/history?subjectId=${subjectId}`);
  return request<StudyNoteRecord[]>(`/notes/history?docId=${docId}`);
}

export async function generateStudyNote(docId: number, requirements?: string, signal?: AbortSignal, sectionContext?: string, startChunk?: number, endChunk?: number, studyMode?: string, examTrack?: string): Promise<StudyNoteRecord> {
  const body: Record<string, string> = { docId: String(docId) };
  if (requirements) body.requirements = requirements;
  if (sectionContext) body.sectionContext = sectionContext;
  if (startChunk != null) body.startChunk = String(startChunk);
  if (endChunk != null) body.endChunk = String(endChunk);
  if (studyMode) body.studyMode = studyMode;
  if (examTrack) body.examTrack = examTrack;
  return request<StudyNoteRecord>("/notes/generate", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  }, 300_000);
}

/** 流式生成笔记 — XHR + SSE（传 subjectId 时为学科级跨文档综合笔记） */
export function generateStudyNoteStream(
  docId: number | null,
  opts: {
    subjectId?: number;
    requirements?: string;
    sectionContext?: string;
    startChunk?: number;
    endChunk?: number;
    studyMode?: string;
    examTrack?: string;
    signal?: AbortSignal;
    onToken: (token: string) => void;
    onProgress?: (progress: number) => void;
    onDone: (meta: { deckId: number; docId?: number; subjectId?: number; title: string; sourceSummary?: string; createdAt?: string }) => void;
    onError: (msg: string) => void;
  }
): void {
  const body: Record<string, string> = {};
  if (opts.subjectId) body.subjectId = String(opts.subjectId);
  else body.docId = String(docId);
  if (opts.requirements) body.requirements = opts.requirements;
  if (opts.sectionContext) body.sectionContext = opts.sectionContext;
  if (opts.startChunk != null) body.startChunk = String(opts.startChunk);
  if (opts.endChunk != null) body.endChunk = String(opts.endChunk);
  if (opts.studyMode) body.studyMode = opts.studyMode;
  if (opts.examTrack) body.examTrack = opts.examTrack;
  xhrSSE(`${BASE}/notes/stream`, JSON.stringify(body), opts.signal, opts);
}

export async function updateStudyNote(id: number, data: { content?: string; title?: string }): Promise<StudyNoteRecord> {
  return request<StudyNoteRecord>(`/notes/${id}`, {
    method: "PUT",
    body: JSON.stringify(data),
  });
}

export async function deleteStudyNote(id: number): Promise<void> {
  return request<void>(`/notes/${id}`, { method: "DELETE" });
}

// ===== 卡片组 (Deck) =====

export interface DeckRecord {
  id: number;
  docId: number | null;
  /** 学科级卡组有值（此时 docId 为 null） */
  subjectId?: number | null;
  title: string;
  type: "FLASHCARD" | "QUIZ" | "MIND_MAP" | "NOTE";
  createdAt: string;
}

export async function listDecks(docId?: number, type?: string, subjectId?: number, aggregated?: boolean): Promise<DeckRecord[]> {
  const params = new URLSearchParams();
  if (docId) params.set("docId", String(docId));
  if (subjectId) params.set("subjectId", String(subjectId));
  if (type) params.set("type", type);
  if (aggregated) params.set("aggregated", "true");
  return request<DeckRecord[]>(`/decks?${params.toString()}`);
}

export async function deleteDeck(id: number): Promise<void> {
  return request<void>(`/decks/${id}`, { method: "DELETE" });
}

// ===== 学习卡片 =====

export interface FlashcardItem {
  id: number;
  question: string;
  answer: string;
  explanation?: string;
  sourceSegment?: string;
  isImportant?: boolean;
}

export async function listFlashcards(docId?: number, sessionId?: number): Promise<FlashcardItem[]> {
  const params = sessionId ? `?sessionId=${sessionId}` : docId ? `?docId=${docId}` : "";
  return request<FlashcardItem[]>(`/flashcards${params}`);
}

export async function listFlashcardsByDeck(deckId: number, important?: boolean): Promise<FlashcardItem[]> {
  const params = new URLSearchParams({ deckId: String(deckId) });
  if (important) params.set("important", "true");
  return request<FlashcardItem[]>(`/flashcards?${params.toString()}`);
}

export async function generateFlashcards(docId?: number, docUuid?: string, sessionId?: number, signal?: AbortSignal, sectionContext?: string, startChunk?: number, endChunk?: number, subjectId?: number): Promise<FlashcardItem[]> {
  const body: Record<string, string> = {};
  if (subjectId) { body.subjectId = String(subjectId); }
  else {
    if (sessionId) body.sessionId = String(sessionId);
    if (docId) body.docId = String(docId);
    if (docUuid) body.docUuid = docUuid;
    if (sectionContext) body.sectionContext = sectionContext;
    if (startChunk != null) body.startChunk = String(startChunk);
    if (endChunk != null) body.endChunk = String(endChunk);
  }
  return request<FlashcardItem[]>("/flashcards/generate", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  }, 300_000);
}

export async function updateFlashcard(id: number, data: Partial<FlashcardItem>): Promise<void> {
  return request<void>(`/flashcards/${id}`, { method: "PUT", body: JSON.stringify(data) });
}
export async function deleteFlashcard(id: number): Promise<void> {
  return request<void>(`/flashcards/${id}`, { method: "DELETE" });
}

/** SM-2 间隔重复: 提交自评 (quality: 1=忘了 2=模糊 3=记住 4=秒答) */
export async function reviewFlashcard(id: number, quality: number): Promise<FlashcardItem> {
  return request<FlashcardItem>(`/flashcards/${id}/review`, {
    method: "PUT",
    body: JSON.stringify({ quality }),
  });
}

/** 查询到期需复习的卡片 */
export async function listDueFlashcards(docId: number, subjectId?: number): Promise<FlashcardItem[]> {
  if (subjectId) {
    return request<FlashcardItem[]>(`/flashcards/due?subjectId=${subjectId}`);
  }
  return request<FlashcardItem[]>(`/flashcards/due?docId=${docId}`);
}

/** 切换卡片重要标记 */
export async function toggleFlashcardImportant(id: number): Promise<FlashcardItem> {
  return request<FlashcardItem>(`/flashcards/${id}/important`, { method: "PUT" });
}

// ===== 测试题 =====

export interface QuizItem {
  id: number;
  question: string;
  options: string[];
  answer: string;
  explanation?: string;
  quizType?: string;
  difficulty?: number;
  /** 校验状态: UNVERIFIED|PASSED|FAILED|NEEDS_REVIEW */
  verifyStatus?: string;
  /** 核验说明(存疑原因/核实备注) */
  verifyReason?: string;
}

/** 选择题答案归一化: 兼容存量字母格式 ("A,C,D") — 按选项下标映射为完整选项文本, 已是文本的原样返回 */
function normalizeMultiAnswer(answer: string, options: string[]): string {
  const parts = answer.split(",").map((s) => s.trim()).filter(Boolean);
  if (parts.length === 0 || options.length === 0) return answer;
  const allLetters = parts.every((p) => /^[A-Ea-e]\.?$/.test(p));
  if (!allLetters) return answer;
  return parts.map((p) => options[p.trim().charAt(0).toUpperCase().charCodeAt(0) - 65]).join(",");
}

function mapQuiz(raw: Record<string, unknown>): QuizItem {
  const options = typeof raw.options === "string" ? (() => { try { return JSON.parse(raw.options as string); } catch { console.warn("选项数据解析失败"); return []; } })() : (raw.options as string[] ?? []);
  return {
    id: Number(raw.id ?? 0),
    question: String(raw.question ?? ""),
    options,
    answer: normalizeMultiAnswer(String(raw.answer ?? ""), options),
    explanation: raw.explanation ? String(raw.explanation) : undefined,
    quizType: raw.quizType ? String(raw.quizType) : undefined,
    difficulty: raw.difficulty ? Number(raw.difficulty) : undefined,
    verifyStatus: raw.verifyStatus ? String(raw.verifyStatus) : undefined,
    verifyReason: raw.verifyReason ? String(raw.verifyReason) : undefined,
  };
}

export async function listQuizzes(docId?: number, sessionId?: number): Promise<QuizItem[]> {
  const params = sessionId ? `?sessionId=${sessionId}` : docId ? `?docId=${docId}` : "";
  const raw = await request<Array<Record<string, unknown>>>(`/quizzes${params}`);
  return raw.map(mapQuiz);
}

export async function listQuizzesByDeck(deckId: number): Promise<QuizItem[]> {
  const raw = await request<Array<Record<string, unknown>>>(`/quizzes?deckId=${deckId}`);
  return raw.map(mapQuiz);
}

export interface QuizAttemptRecord {
  id: number;
  userId: number;
  docId: number;
  deckId: number;
  totalQuestions: number;
  correctCount: number;
  scorePercent: number;
  answerDetails: string;
  createdAt: string;
}

export async function saveQuizAttempt(attempt: {
  /** 学科级卡组答题时为空（后端按 deckId 归属学科） */
  docId?: number;
  deckId: number;
  totalQuestions: number;
  correctCount: number;
  scorePercent: number;
  answerDetails: string;
  /** QUIZ=正式测验 | REVIEW=错题回顾（统计与历史按类型区分） */
  attemptType?: string;
}): Promise<QuizAttemptRecord> {
  return request<QuizAttemptRecord>("/quizzes/attempts", {
    method: "POST",
    body: JSON.stringify(attempt),
  });
}

export async function listQuizAttempts(docId: number, limit = 50, subjectId?: number): Promise<QuizAttemptRecord[]> {
  if (subjectId) {
    return request<QuizAttemptRecord[]>(`/quizzes/attempts?subjectId=${subjectId}&limit=${limit}`);
  }
  return request<QuizAttemptRecord[]>(`/quizzes/attempts?docId=${docId}&limit=${limit}`);
}

export async function generateQuizzes(docId?: number, docUuid?: string, sessionId?: number, signal?: AbortSignal, sectionContext?: string, startChunk?: number, endChunk?: number, subjectId?: number): Promise<QuizItem[]> {
  const body: Record<string, string> = {};
  if (subjectId) { body.subjectId = String(subjectId); }
  else {
    if (sessionId) body.sessionId = String(sessionId);
    if (docId) body.docId = String(docId);
    if (docUuid) body.docUuid = docUuid;
    if (sectionContext) body.sectionContext = sectionContext;
    if (startChunk != null) body.startChunk = String(startChunk);
    if (endChunk != null) body.endChunk = String(endChunk);
  }
  return request<QuizItem[]>("/quizzes/generate", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  }, 300_000);
}

export async function updateQuiz(id: number, data: { question?: string; options?: string[]; answer?: string; explanation?: string }): Promise<void> {
  const body: Record<string, unknown> = {};
  if (data.question !== undefined) body.question = data.question;
  if (data.answer !== undefined) body.answer = data.answer;
  if (data.explanation !== undefined) body.explanation = data.explanation;
  if (data.options !== undefined) body.options = JSON.stringify(data.options);
  return request<void>(`/quizzes/${id}`, { method: "PUT", body: JSON.stringify(body) });
}
export async function deleteQuiz(id: number): Promise<void> {
  return request<void>(`/quizzes/${id}`, { method: "DELETE" });
}

/** 全局错题本 */
export interface ErrorBookItem {
  quizId: number;
  question: string;
  options: string;
  answer: string;
  explanation?: string;
  quizType?: string;
  errorCount: number;
  deckId: number;
  verifyStatus?: string;
  verifyReason?: string;
}

export async function listErrorBook(docId: number, signal?: AbortSignal): Promise<ErrorBookItem[]> {
  const raw = await request<ErrorBookItem[]>(`/quizzes/error-book?docId=${docId}`, { signal });
  return raw.map((q) => {
    let parsed: string[] = [];
    try { parsed = typeof q.options === "string" ? JSON.parse(q.options) : (q.options as unknown as string[]); } catch { parsed = []; }
    return {
      ...q,
      options: typeof q.options === "string" ? q.options : JSON.stringify(q.options),
      answer: normalizeMultiAnswer(q.answer, parsed),
    };
  });
}

/** 获取已掌握的错题 ID 列表 */
export async function listMasteredQuizzes(docId: number): Promise<number[]> {
  return request<number[]>(`/quizzes/mastered?docId=${docId}`);
}

/** 标记错题已掌握 */
export async function markQuizMastered(quizId: number): Promise<void> {
  return request<void>(`/quizzes/${quizId}/master`, { method: "PUT" });
}

/** 取消错题掌握标记 */
export async function unmarkQuizMastered(quizId: number): Promise<void> {
  return request<void>(`/quizzes/${quizId}/master`, { method: "DELETE" });
}

/** 题目存疑上报 (verifyStatus → NEEDS_REVIEW) */
export async function reportQuizIssue(quizId: number, reason: string): Promise<void> {
  return request<void>(`/quizzes/${quizId}/report`, {
    method: "POST",
    body: JSON.stringify({ reason }),
  });
}

/** 更新题目核验状态 (PASSED=已核实 / FAILED=确认有误 / UNVERIFIED=撤销) */
export async function setQuizVerifyStatus(quizId: number, status: string, note?: string): Promise<void> {
  return request<void>(`/quizzes/${quizId}/verify`, {
    method: "PUT",
    body: JSON.stringify({ status, note }),
  });
}

/** 按知识点统计正确率 (薄弱度热力图) */
export interface WeaknessItem {
  deckId: number;
  totalQuestions: number;
  correctCount: number;
  accuracyRate: number;
}

export async function listWeakness(docId: number): Promise<WeaknessItem[]> {
  return request<WeaknessItem[]>(`/quizzes/weakness?docId=${docId}`);
}

/** 学科级错题本 */
export async function listErrorBookBySubject(subjectId: number, signal?: AbortSignal): Promise<ErrorBookItem[]> {
  const raw = await request<ErrorBookItem[]>(`/quizzes/error-book?subjectId=${subjectId}`, { signal });
  return raw.map((q) => {
    let parsed: string[] = [];
    try { parsed = typeof q.options === "string" ? JSON.parse(q.options) : (q.options as unknown as string[]); } catch { parsed = []; }
    return {
      ...q,
      options: typeof q.options === "string" ? q.options : JSON.stringify(q.options),
      answer: normalizeMultiAnswer(q.answer, parsed),
    };
  });
}

/** 学科级薄弱度热力 */
export async function listWeaknessBySubject(subjectId: number): Promise<WeaknessItem[]> {
  return request<WeaknessItem[]>(`/quizzes/weakness?subjectId=${subjectId}`);
}

// ===== 学科空间 (Subject Workspace) =====

export interface SubjectRecord {
  id: number;
  name: string;
  description?: string;
  color?: string;
  targetExamDate?: string;
  status: string;
  isDefault: boolean;
  documentCount: number;
  createdAt: string;
}

export interface SubjectUpsertPayload {
  name?: string;
  description?: string;
  color?: string;
  targetExamDate?: string;
  status?: string;
}

export async function listSubjects(): Promise<SubjectRecord[]> {
  return request<SubjectRecord[]>("/subjects");
}

export async function createSubject(payload: SubjectUpsertPayload): Promise<SubjectRecord> {
  return request<SubjectRecord>("/subjects", { method: "POST", body: JSON.stringify(payload) });
}

export async function updateSubject(id: number, payload: SubjectUpsertPayload): Promise<SubjectRecord> {
  return request<SubjectRecord>(`/subjects/${id}`, { method: "PUT", body: JSON.stringify(payload) });
}

export async function deleteSubject(id: number): Promise<void> {
  return request<void>(`/subjects/${id}`, { method: "DELETE" });
}

export async function listSubjectDocuments(id: number): Promise<DocRecord[]> {
  return request<DocRecord[]>(`/subjects/${id}/documents`);
}

export async function addSubjectDocuments(id: number, documentIds: number[]): Promise<number> {
  return request<number>(`/subjects/${id}/documents`, { method: "POST", body: JSON.stringify({ documentIds }) });
}

export async function removeSubjectDocument(id: number, docId: number): Promise<void> {
  return request<void>(`/subjects/${id}/documents/${docId}`, { method: "DELETE" });
}

export async function reorderSubjectDocuments(id: number, documentIds: number[]): Promise<void> {
  return request<void>(`/subjects/${id}/documents/order`, { method: "PUT", body: JSON.stringify({ documentIds }) });
}

// ===== 资料广场 (Content Hub) =====

export interface HubListResponse {
  items: DocRecord[];
  total: number;
  page: number;
  size: number;
  hasMore: boolean;
}

export async function listHubDocuments(category?: string, keyword?: string, page = 1, size = 12): Promise<HubListResponse> {
  const params = new URLSearchParams();
  if (category) params.set("category", category);
  if (keyword) params.set("keyword", keyword);
  params.set("page", String(page));
  params.set("size", String(size));
  return request<HubListResponse>(`/hub/documents?${params.toString()}`);
}

/** 预定义分类（与后端 HubCategories 一致） */
export async function getHubCategories(): Promise<string[]> {
  return request<string[]>("/hub/categories");
}

export interface HubPreview {
  id: number;
  title: string;
  description?: string | null;
  category?: string | null;
  yearLabel?: string | null;
  sourceType?: string | null;
  chunkCount?: number | null;
  ownerName?: string;
  createdAt?: string;
  sections?: { title: string; summary: string }[];
}

export async function previewHubDocument(docId: number): Promise<HubPreview> {
  return request<HubPreview>(`/hub/documents/${docId}/preview`);
}

/** 撤回分享（本人） */
export async function unpublishHubDocument(docId: number): Promise<void> {
  return request<void>(`/hub/documents/${docId}/unpublish`, { method: "POST" });
}

export async function joinHubDocument(docId: number, subjectId: number): Promise<number> {
  return request<number>(`/hub/documents/${docId}/join`, {
    method: "POST",
    body: JSON.stringify({ subjectId }),
  });
}

export async function shareToHub(docId: number, category?: string, yearLabel?: string): Promise<void> {
  return request<void>(`/hub/documents/${docId}/share`, {
    method: "POST",
    body: JSON.stringify({ category, yearLabel }),
  });
}

export async function listMyShares(): Promise<DocRecord[]> {
  return request<DocRecord[]>("/hub/my-shares");
}

// ===== AI 生成学习资料 =====

export interface AiOutlineSection {
  title: string;
  summary: string;
}

export interface AiOutline {
  title: string;
  description: string;
  sections: AiOutlineSection[];
}

export async function generateAiOutline(topic: string): Promise<AiOutline> {
  // 单次 LLM 调用，深思考模型可能超过 30s
  return request<AiOutline>("/documents/ai-generate/outline", {
    method: "POST",
    body: JSON.stringify({ topic }),
  }, 180_000);
}

/** 确认大纲并开始生成，返回占位文档 docId（轮询 status） */
export async function confirmAiGeneration(topic: string, outline: AiOutline): Promise<{ docId: number; documentId: string; status: string }> {
  return request<{ docId: number; documentId: string; status: string }>("/documents/ai-generate", {
    method: "POST",
    body: JSON.stringify({ topic, ...outline }),
  });
}

export async function getAiGenerateStatus(docId: number): Promise<DocRecord> {
  return request<DocRecord>(`/documents/ai-generate/${docId}/status`);
}

/** 取消 AI 生成（删除占位文档） */
export async function cancelAiGeneration(docId: number): Promise<void> {
  return request<void>(`/documents/ai-generate/${docId}/cancel`, { method: "POST" });
}

/** 今日 AI 生成配额（兼容旧路径；新代码用 getQuotaMe） */
export async function getAiQuota(): Promise<{ used: number; limit: number; remaining: number }> {
  return request<{ used: number; limit: number; remaining: number }>("/documents/ai-generate/quota");
}

// ===== 额度与权益（v2：credits 成本权重口径）=====

export interface QuotaMe {
  planCode: string;
  expireAt?: string | null;
  used: number;
  limit: number;
  /** -1 表示不限（ADMIN） */
  remaining: number;
  resetAt?: string | null;
  unlimited: boolean;
  /** 已解锁的能力开关，如 ["exam","essay"]；Free 无 lecture/slides */
  features: string[];
  /** 各动作的额度权重，用于提示「本次将消耗 N 额度」 */
  weights: Record<string, number>;
}

/** 今日剩余额度 + 当前档位与能力 */
export async function getQuotaMe(): Promise<QuotaMe> {
  return request<QuotaMe>("/quota/me");
}

// ===== 站内通知 =====

export interface NotificationRecord {
  id: number;
  type: string;
  title: string;
  content?: string | null;
  link?: string | null;
  read: boolean;
  createdAt: string;
}

export async function listNotifications(limit = 20): Promise<NotificationRecord[]> {
  return request<NotificationRecord[]>(`/notifications?limit=${limit}`);
}

export async function getUnreadNotificationCount(): Promise<number> {
  return request<number>("/notifications/unread-count");
}

export async function markNotificationRead(id: number): Promise<void> {
  return request<void>(`/notifications/${id}/read`, { method: "PUT" });
}

export async function markAllNotificationsRead(): Promise<void> {
  return request<void>("/notifications/read-all", { method: "PUT" });
}

// ===== 广场审核（管理员） =====

export async function listPendingHubDocuments(): Promise<DocRecord[]> {
  return request<DocRecord[]>("/admin/hub/pending");
}

export async function reviewHubDocument(docId: number, approve: boolean, reason?: string, official?: boolean): Promise<void> {
  return request<void>(`/admin/hub/${docId}/review`, {
    method: "POST",
    body: JSON.stringify({ approve, reason, official }),
  });
}

// ===== 数据资产看板 (Stats) =====

export interface DataAssetMetrics {
  totalDocuments: number;
  totalCharsProcessed: number;
  totalDecks: number;
  totalMindMaps: number;
  totalStudyNotes: number;
  totalFlashcards: number;
  totalQuizzes: number;
  totalChatExchanges: number;
  avgChunksPerDocument: number;
  vectorCoverageRate: number;
}

export interface EfficiencyMetrics {
  estimatedPrepTimeReduction: string;
  estimatedLearningEfficiencyGain: string;
  dataToAssetConversionRate: string;
}

export interface GovernanceMetrics {
  auditPassRate: number;
  totalAuditLogs: number;
  traceableResponseRate: number;
}

export interface EvalMetrics {
  hitRate: number;
  avgFaithfulness: number;
  avgCorrectness: number;
  compositeScore: number;
  totalQuestions: number;
}

export interface StatsResponse {
  dataAssetMetrics: DataAssetMetrics;
  efficiencyMetrics: EfficiencyMetrics;
  governanceMetrics: GovernanceMetrics;
  evalMetrics?: EvalMetrics;
}

export async function getStats(): Promise<StatsResponse> {
  return request<StatsResponse>("/stats");
}

export async function getStatsReport(): Promise<{ format: string; title: string; content: string }> {
  return request<{ format: string; title: string; content: string }>("/stats/report");
}

export interface LearningStatsResponse {
  today: {
    flashcardReviews: number;
    quizAttempts: number;
    quizAccuracy: number;
    totalQuestionsAnswered: number;
    totalCorrect: number;
  };
  weekly: {
    date: string;
    flashcardReviews: number;
    quizAttempts: number;
    quizAccuracy: number;
  }[];
  allTime: {
    totalFlashcardReviews: number;
    totalQuizAttempts: number;
    avgQuizAccuracy: number;
    streakDays: number;
  };
}

export async function getLearningStats(): Promise<LearningStatsResponse> {
  return request<LearningStatsResponse>("/stats/learning");
}

export interface LearnerDashboardResponse {
  today: {
    reviewedCards: number;
    quizAttempts: number;
    quizAccuracy: number;
    correctCount: number;
    totalAnswered: number;
  };
  rhythm: {
    streakDays: number;
    weekly: { date: string; reviews: number; quizzes: number }[];
    monthly: { date: string; reviews: number; quizzes: number }[];
  };
  achievement: {
    totalReviews: number;
    totalQuizzes: number;
    avgAccuracy: number;
    totalDocs: number;
    totalFlashcards: number;
    totalQuizQuestions: number;
  };
  dueDocs: { docId: number; docName: string; dueCount: number }[];
  topErrors: {
    quizId: number;
    question: string;
    answer: string;
    explanation?: string;
    errorCount: number;
    docId: number;
    docName: string;
  }[];
  deckWeaknesses: {
    docId: number;
    docName: string;
    totalQuestions: number;
    correctCount: number;
    accuracyRate: number;
  }[];
  docProgress: {
    docId: number;
    docName: string;
    totalCards: number;
    reviewedCards: number;
    quizAccuracy: number;
    quizTotal: number;
  }[];
  todayTimeline: {
    time: string;
    type: "review" | "quiz";
    description: string;
    docName: string;
    docId: number;
  }[];
  weeklySummary: {
    reviews: number;
    quizzes: number;
    accuracy: number;
    activeDays: number;
    topDocName: string;
    topDocReviews: number;
    prevReviews: number;
    prevQuizzes: number;
    prevAccuracy: number;
    /** 到期按时复习率 0-100 */
    onTimeRate: number;
    /** 累计错题数 */
    wrongTotal: number;
    /** 错题掌握率 0-100 */
    errorMasteryRate: number;
  };
}

export async function getLearnerDashboard(): Promise<LearnerDashboardResponse> {
  return request<LearnerDashboardResponse>("/stats/learner");
}

// ===== FlowNote 持续学习日志 =====

export interface FlowNoteItem {
  id: number;
  userId: number;
  docId: number;
  sessionId?: string;
  category: "KEY_POINT" | "QUESTION" | "EXAMPLE" | "REVIEW";
  title: string;
  content: string;
  sourceSegment?: string;
  sourceType: "AI_GENERATED" | "USER_WRITTEN" | "CHAT_EXTRACTED";
  isReviewed: number;
  reviewedAt?: string;
  createdAt: string;
}

export interface FlowNoteStats {
  total: number;
  reviewed: number;
  reviewRate: number;
  byCategory: Record<string, number>;
}

export async function listFlowNotes(docId: number, category?: string, signal?: AbortSignal): Promise<FlowNoteItem[]> {
  const params = new URLSearchParams({ docId: String(docId) });
  if (category) params.set("category", category);
  return request<FlowNoteItem[]>(`/flownote?${params.toString()}`, { signal });
}

export async function extractFlowNotes(docId: number, sessionId?: string, maxExchanges?: number): Promise<FlowNoteItem[]> {
  return request<FlowNoteItem[]>("/flownote/extract", {
    method: "POST",
    body: JSON.stringify({ docId, sessionId, maxExchanges: maxExchanges ?? 10 }),
  });
}

export async function createFlowNote(note: {
  docId: number;
  category: string;
  title: string;
  content: string;
  sessionId?: string;
}): Promise<FlowNoteItem> {
  return request<FlowNoteItem>("/flownote/entries", {
    method: "POST",
    body: JSON.stringify(note),
  });
}

export async function updateFlowNote(id: number, note: Partial<FlowNoteItem>): Promise<void> {
  return request<void>(`/flownote/entries/${id}`, {
    method: "PUT",
    body: JSON.stringify(note),
  });
}

export async function deleteFlowNote(id: number): Promise<void> {
  return request<void>(`/flownote/entries/${id}`, { method: "DELETE" });
}

export async function markFlowNoteReviewed(id: number): Promise<void> {
  return request<void>(`/flownote/entries/${id}/review`, { method: "PUT" });
}

export async function getFlowNoteStats(docId: number, signal?: AbortSignal): Promise<FlowNoteStats> {
  return request<FlowNoteStats>(`/flownote/stats?docId=${docId}`, { signal });
}

// ===== 知识图谱 (Knowledge Graph) =====

export interface ConceptNode {
  id: number;
  name: string;
  definition?: string;
  importance: number;
  documentCount: number;
}

export interface RelationshipLink {
  id: number;
  sourceConceptId: number;
  targetConceptId: number;
  relationshipType: string;
  description?: string;
  strength: number;
}

export interface KnowledgeGraphData {
  concepts: ConceptNode[];
  relationships: RelationshipLink[];
}

export interface ConceptDetail {
  concept: ConceptNode;
  relationships: { id: number; sourceId: number; targetId: number; type: string; description?: string; strength: number }[];
  relatedConcepts: ConceptNode[];
  sourceDocuments: { docId: number; docUuid?: string; mentionText?: string }[];
}

export interface ConceptDocSource {
  docId: number;
  docUuid?: string;
  docTitle?: string;
  fileName?: string;
  sessionId?: number;
  mentionText?: string;
}

export async function getKnowledgeGraph(subjectId?: number): Promise<KnowledgeGraphData | null> {
  const qs = subjectId ? `?subjectId=${subjectId}` : "";
  return request<KnowledgeGraphData | null>(`/knowledge-graph${qs}`);
}

export async function generateKnowledgeGraph(subjectId?: number): Promise<KnowledgeGraphData> {
  const qs = subjectId ? `?subjectId=${subjectId}` : "";
  // 同步 LLM 长任务（遍历全部/学科内文档 + 概念关系推理），给足 5 分钟
  return request<KnowledgeGraphData>(`/knowledge-graph/generate${qs}`, { method: "POST" }, 300_000);
}

export async function getConceptDetail(conceptId: number): Promise<ConceptDetail> {
  return request<ConceptDetail>(`/knowledge-graph/concepts/${conceptId}`);
}

export async function getConceptDocuments(conceptId: number): Promise<ConceptDocSource[]> {
  return request<ConceptDocSource[]>(`/knowledge-graph/concepts/${conceptId}/documents`);
}

// ===== 文档文件夹 (Document Folders) =====

export interface FolderRecord {
  id: number;
  name: string;
  color: string;
  parentId: number | null;
  sortOrder: number;
  docCount: number;
  createdAt: string;
}

export async function listFolders(): Promise<FolderRecord[]> {
  return request<FolderRecord[]>("/folders");
}

export async function createFolder(data: { name: string; color?: string; parentId?: number; sortOrder?: number }): Promise<FolderRecord> {
  return request<FolderRecord>("/folders", {
    method: "POST",
    body: JSON.stringify(data),
  });
}

export async function updateFolder(id: number, data: { name?: string; color?: string; sortOrder?: number }): Promise<void> {
  return request<void>(`/folders/${id}`, {
    method: "PUT",
    body: JSON.stringify(data),
  });
}

export async function deleteFolder(id: number): Promise<void> {
  return request<void>(`/folders/${id}`, { method: "DELETE" });
}

export async function moveDocumentToFolder(docId: number, folderId: number | null): Promise<void> {
  return request<void>(`/folders/documents/${docId}/move`, {
    method: "PUT",
    body: JSON.stringify({ folderId }),
  });
}

// ===== 应试模式 (Exam Mode) =====

export interface StudyProfile {
  docId: number;
  studyMode: string;
  examTrack: string | null;
  examDate: string | null;
  suggestedExamTrack: string | null;
  suggestedStudyMode: string | null;
  subjectType: string | null;
}

export interface SectionItem {
  sectionId: string;
  title: string;
  level: number;
  weight: string;
  startChunk: number;
  endChunk: number;
  keyConcepts: string[];
  quizCount: number;
  quizTarget: number;
  cardCount: number;
  cardTarget: number;
  status: string;
  mastery: number;
  accuracy?: number;
}

export interface SectionCoverageData {
  sections: SectionItem[];
  summary: {
    totalSections: number;
    readySections: number;
    overallCoverage: number;
  };
}

export interface ChapterGenerateResult {
  sectionId: string;
  sectionTitle: string;
  quizDeckId: number;
  cardDeckId: number;
  quizzesGenerated: number;
  cardsGenerated: number;
  coverage: { status: string; mastery: number };
  warnings?: string[];
}

export async function getStudyProfile(docId: number): Promise<StudyProfile> {
  return request<StudyProfile>(`/exam/documents/${docId}/study-profile`);
}

export async function updateStudyProfile(docId: number, data: {
  studyMode?: string;
  examTrack?: string;
  examDate?: string;
}): Promise<void> {
  return request<void>(`/exam/documents/${docId}/study-profile`, {
    method: "PUT",
    body: JSON.stringify(data),
  });
}

export async function getSections(docId: number): Promise<SectionCoverageData> {
  return request<SectionCoverageData>(`/exam/documents/${docId}/sections`);
}

export async function generateChapter(
  docId: number,
  sectionId: string,
  data: {
    contentTypes?: string[];
    targetQuizCount?: number;
    targetCardCount?: number;
    studyMode?: string;
    examTrack?: string;
  }
): Promise<ChapterGenerateResult> {
  return request<ChapterGenerateResult>(
    `/exam/documents/${docId}/sections/${sectionId}/generate`,
    { method: "POST", body: JSON.stringify(data) }
  );
}

// ===== 管理员端 (Admin) =====

export interface AdminUser {
  id: number;
  username: string;
  displayName?: string;
  email: string;
  role: string;
  status: number;
  docCount: number;
  lastUploadDate?: string;
  recentQuizAttempts: number;
  recentFlashcardReviews: number;
  activityLevel: "active" | "uploaded" | "none";
  createdAt?: string;
  updatedAt?: string;
}

export interface AdminActivityEvent {
  type: "upload" | "quiz" | "flashcard" | "chat";
  userId: number;
  username: string;
  description: string;
  time?: string;
}

export async function listAdminUsers(): Promise<AdminUser[]> {
  return request<AdminUser[]>("/admin/users");
}

export async function listAdminActivity(): Promise<AdminActivityEvent[]> {
  return request<AdminActivityEvent[]>("/admin/activity");
}

export async function updateUserRole(id: number, role: string): Promise<void> {
  return request<void>(`/admin/users/${id}/role`, {
    method: "PUT",
    body: JSON.stringify({ role }),
  });
}

export async function toggleUserStatus(id: number, status: number): Promise<void> {
  return request<void>(`/admin/users/${id}/status`, {
    method: "PUT",
    body: JSON.stringify({ status }),
  });
}

export interface AdminDocument {
  id: number;
  fileName: string;
  title: string;
  fileType: string;
  fileSize: number;
  status: string;
  chunkCount?: number;
  userId: number;
  username: string;
  displayName?: string;
  createdAt?: string;
}

export interface UserDetail {
  id: number;
  username: string;
  displayName?: string;
  email: string;
  role: string;
  status: number;
  createdAt?: string;
  documents: { docId: number; fileName: string; title: string; fileType: string; fileSize: number; status: string; createdAt?: string }[];
  recentQuizAttempts: number;
  recentFlashcardReviews: number;
  recentChatExchanges: number;
}

export interface AiUsageItem {
  userId: number;
  username: string;
  displayName?: string;
  totalFlashcards: number;
  totalQuizzes: number;
  totalMindMaps: number;
  totalStudyNotes: number;
  totalChatExchanges: number;
}

export interface StorageInfo {
  uploadDirSize: number;
  uploadDirSizeFormatted: string;
  totalDisk?: string;
  freeDisk?: string;
  usedDisk?: string;
  perUser: { userId: number; username: string; displayName?: string; totalSize: number; fileCount: number }[];
}

export async function listAdminDocuments(): Promise<AdminDocument[]> {
  return request<AdminDocument[]>("/admin/documents");
}

export async function getUserDetail(id: number): Promise<UserDetail> {
  return request<UserDetail>(`/admin/users/${id}/detail`);
}

export async function getAiUsage(): Promise<AiUsageItem[]> {
  return request<AiUsageItem[]>("/admin/ai-usage");
}

export async function getStorageInfo(): Promise<StorageInfo> {
  return request<StorageInfo>("/admin/storage");
}

export async function exportUsersCsv(): Promise<Blob> {
  const res = await fetch(`${BASE}/admin/users/export`, { credentials: "same-origin" });
  if (!res.ok) throw new Error("导出失败");
  return res.blob();
}

// ===== 主观题批改 (Essay) =====

/** 采分点核对项 */
export interface EssayPointCheck {
  point: string;
  status: "FULL" | "PARTIAL" | "MISSED";
  note: string;
}

/** 逐段批注项 */
export interface EssayParagraphComment {
  quote: string;
  comment: string;
}

/** 批改反馈详情 */
export interface EssayFeedback {
  score: number;
  pointCheck: EssayPointCheck[];
  paragraphComments: EssayParagraphComment[];
  strengths: string[];
  weaknesses: string[];
  suggestions: string[];
  referenceAnswer: string;
}

/** 主观题批改记录 */
export interface EssayRecord {
  id: number;
  docId: number;
  question: string;
  answer: string;
  score: number;
  feedback?: EssayFeedback | string; // 后端 JSON 列可能序列化为字符串
  sourceSegment?: string;
  sectionId?: string;
  createdAt: string;
}

/** AI 生成主观题题目 */
export async function generateEssayQuestion(
  body: {
    docId: number;
    docUuid?: string | null;
    sessionId?: number | null;
    sectionContext?: string;
    startChunk?: number;
    endChunk?: number;
  },
  signal?: AbortSignal,
): Promise<{ question: string; sourceSegment: string }> {
  return request("/essays/generate-question", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  }, 180_000);
}

/** 提交批改 */
export async function gradeEssay(
  body: {
    docId: number;
    docUuid?: string | null;
    sessionId?: number | null;
    question: string;
    answer: string;
    sectionContext?: string;
    startChunk?: number;
    endChunk?: number;
  },
  signal?: AbortSignal,
): Promise<EssayRecord> {
  // 判分为同步 LLM 长任务（逐点采分 + 生成报告）
  return request("/essays/grade", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  }, 300_000);
}

/** 查询批改记录列表 */
export async function listEssays(docId: number): Promise<EssayRecord[]> {
  return request(`/essays?docId=${docId}`);
}

/** 删除批改记录 */
export async function deleteEssay(id: number): Promise<void> {
  return request(`/essays/${id}`, { method: "DELETE" });
}

// ===== 学习计划 (Study Plan) =====

export interface StudyPlanItem {
  id: number;
  dayIndex: number;
  sortOrder: number;
  docId: number | null;
  conceptName: string | null;
  activityType: "READ_NOTE" | "REVIEW_CARDS" | "TAKE_QUIZ" | "WRITE_ESSAY";
  title: string;
  estimatedMinutes: number;
  status: "PENDING" | "DONE" | "SKIPPED";
  completedAt: string | null;
}

export interface StudyPlanResponse {
  id: number;
  title: string;
  targetDate: string | null;
  dailyMinutes: number;
  days: number;
  createdAt: string;
  items: StudyPlanItem[];
}

/** AI 生成学习计划 */
export async function generateStudyPlan(
  body: { dailyMinutes?: number; days?: number; targetDate?: string },
  signal?: AbortSignal,
): Promise<StudyPlanResponse> {
  return request<StudyPlanResponse>("/study-plan/generate", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  });
}

/** 获取当前活跃的 ACTIVE 学习计划 */
export async function getStudyPlan(): Promise<StudyPlanResponse | null> {
  return request<StudyPlanResponse | null>("/study-plan");
}

/** 更新单个任务状态 */
export async function updateStudyPlanItem(
  id: number,
  status: string,
): Promise<StudyPlanItem> {
  return request<StudyPlanItem>(`/study-plan/items/${id}`, {
    method: "PUT",
    body: JSON.stringify({ status }),
  });
}

/** 删除学习计划（级联删除所有任务） */
export async function deleteStudyPlan(): Promise<void> {
  return request<void>("/study-plan", { method: "DELETE" });
}

// ===== 全真模考 (Exam Simulator) =====

export interface ExamQuiz {
  id: number;
  question: string;
  options: string[];
  /** 考试阶段不下发正确答案（交卷/查看报告后才返回），故为可选 */
  answer?: string;
  explanation?: string;
  quizType: "SINGLE" | "MULTI" | "JUDGE" | "FILL_BLANK";
  difficulty?: number;
}

/** 把后端返回的 quiz item（options 可能是 JSON 字符串）转为 ExamQuiz */
function parseExamQuiz(raw: Record<string, unknown>): ExamQuiz {
  let opts: string[] = [];
  if (typeof raw.options === "string") {
    try { opts = JSON.parse(raw.options as string); } catch { opts = []; }
  } else if (Array.isArray(raw.options)) {
    opts = raw.options as string[];
  }
  return {
    id: Number(raw.id ?? 0),
    question: String(raw.question ?? ""),
    options: opts,
    answer: normalizeMultiAnswer(String(raw.answer ?? ""), opts),
    explanation: raw.explanation ? String(raw.explanation) : undefined,
    quizType: (raw.quizType as ExamQuiz["quizType"]) ?? "SINGLE",
    difficulty: raw.difficulty ? Number(raw.difficulty) : undefined,
  };
}

export interface ExamAnswerItem {
  quizId: number;
  selected: string;
  correct: boolean;
}

export interface ExamReport {
  typeBreakdown: { type: string; label: string; correct: number; total: number; rate: number }[];
  deckBreakdown: { deckId: number; deckTitle: string; correct: number; total: number; rate: number }[];
  weakQuizzes: { quizId: number; question: string; correctAnswer: string; yourAnswer: string; explanation?: string }[];
  suggestions: string[];
}

export interface ExamSessionResponse {
  id: number;
  title: string;
  examTrack?: string;
  totalQuestions: number;
  timeLimitMinutes: number;
  quizzes?: ExamQuiz[];
  answers?: ExamAnswerItem[];
  scorePercent?: number;
  report?: ExamReport;
  status: string;
  submittedAt?: string;
  createdAt: string;
}

/** POST /exam/sessions — 创建模考会话 */
export async function createExamSession(
  body: { docIds?: number[]; count?: number; minutes?: number },
  signal?: AbortSignal,
): Promise<ExamSessionResponse> {
  const raw = await request<Record<string, unknown>>("/exam/sessions", {
    method: "POST",
    body: JSON.stringify(body),
    signal,
  });
  // 解析 quizzes 数组中的 options 字段
  if (Array.isArray(raw.quizzes)) {
    raw.quizzes = raw.quizzes.map((q) => parseExamQuiz(q as Record<string, unknown>));
  }
  return raw as unknown as ExamSessionResponse;
}

/** GET /exam/sessions/{id} — 获取模考会话（含题目全量） */
export async function getExamSession(id: number): Promise<ExamSessionResponse> {
  const raw = await request<Record<string, unknown>>(`/exam/sessions/${id}`);
  if (Array.isArray(raw.quizzes)) {
    raw.quizzes = raw.quizzes.map((q) => parseExamQuiz(q as Record<string, unknown>));
  }
  return raw as unknown as ExamSessionResponse;
}

/** POST /exam/sessions/{id}/submit — 交卷 */
export async function submitExamSession(
  id: number,
  answers: { quizId: number; selected: string }[],
): Promise<ExamSessionResponse> {
  return request<ExamSessionResponse>(`/exam/sessions/${id}/submit`, {
    method: "POST",
    body: JSON.stringify({ answers }),
  });
}

/** GET /exam/sessions — 模考历史列表（不含题目） */
export async function listExamSessions(limit = 10): Promise<ExamSessionResponse[]> {
  return request<ExamSessionResponse[]>(`/exam/sessions?limit=${limit}`);
}

/** DELETE /exam/sessions/{id} — 删除模考记录 */
export async function deleteExamSession(id: number): Promise<void> {
  return request<void>(`/exam/sessions/${id}`, { method: "DELETE" });
}

/**
 * 分离 5xx 通用文案与错误编号（traceId）— 编号不 inline 恐吓式展示，
 * 由 UI 提供「复制」动作供报障（审计 F2-006；后端安全边界保留编号于消息尾）。
 */
export function splitApiError(message: string): { text: string; traceId: string | null } {
  const m = message.match(/^(.*?)（错误编号：([0-9a-zA-Z-]+)）$/);
  if (!m) return { text: message, traceId: null };
  return { text: m[1] || message, traceId: m[2] };
}
