/**
 * 讲解文稿 API 封装。
 * 新架构：后端返回结构化场景 JSON，前端模板负责渲染和播放。
 */
import { parseSSEStream } from "./sse";
import { fetchWithTokenRefresh, getAuthHeaders, request } from "./api";

export type LectureTone = "UNDERSTAND" | "EXAM";
export type LectureTemplate = "hook" | "concept" | "flow" | "compare" | "example" | "pitfall" | "recap";
export type LectureRole = "hook" | "concept" | "mechanism" | "example" | "pitfall" | "recap";

export interface LectureOutlineItem {
  no: number;
  title: string;
  role: LectureRole;
  template: LectureTemplate;
  durationSec: number;
  keyPoint: string;
}

export interface LectureVisual {
  headline?: string;
  subtitle?: string;
  bullets?: string[];
  steps?: string[];
  left?: string[];
  right?: string[];
  columns?: string[][];
  question?: string;
  answer?: string;
  takeaways?: string[];
}

export interface NarrationSegment {
  text: string;
  action?: string;
  /** 1-based visual step; the same value may repeat across multiple narration segments. */
  visualStep?: number;
  durationSec?: number;
}

export interface SourceRef {
  chunkIndex?: number | string | null;
  quote?: string;
}

export interface LectureScene {
  sceneNo: number;
  title: string;
  role: LectureRole;
  template: LectureTemplate;
  durationSec: number;
  status: "COMPLETE" | "FAILED";
  errorMsg?: string | null;
  visual: LectureVisual;
  narrationSegments: NarrationSegment[];
  sourceRefs: SourceRef[];
}

export interface LectureDetail {
  id: number;
  docId: number;
  title: string;
  status: "DRAFTED" | "GENERATING" | "COMPLETE" | "PARTIAL" | "FAILED";
  targetMinutes: number;
  tone: LectureTone;
  examTrack?: string | null;
  totalScenes: number;
  createdAt?: string | null;
  outline: LectureOutlineItem[];
  scenes: LectureScene[];
}

export interface LectureSummary {
  id: number;
  docId: number;
  title: string;
  status: LectureDetail["status"];
  targetMinutes: number;
  totalScenes: number;
  createdAt?: string | null;
}

export interface LectureDraftInput {
  docId: number;
  title?: string;
  sectionIds?: string[];
  rangeLabel?: string;
  sectionContext?: string;
  startChunk?: number;
  endChunk?: number;
  targetMinutes?: number;
  tone?: LectureTone;
  examTrack?: string;
}

export interface LectureQuota {
  limit: number;
  used: number;
  remaining: number;
  resetAt: string | null;
}

/**
 * 管理端用户额度行。
 *
 * <p>v2 起额度单位是 credits（成本权重），不再是「讲解次数」：
 * 讲解只是其中一个扣减项（默认权重 40），所以这个数字不等于"今天还能生成几次讲解"。
 */
export interface LectureQuotaUser {
  userId: number;
  username: string;
  displayName?: string | null;
  planCode: string;
  expireAt?: string | null;
  limit: number;
  used: number;
  remaining: number;
  /** ADMIN 豁免时为 true，此时 limit = -1 表示无限 */
  unlimited: boolean;
  /** 今日真实 AI 成本（元），来自 token 流水，与额度口径不同 */
  todayCostYuan: number;
  resetAt?: string | null;
}

export interface LectureStats {
  total: number;
  drafted: number;
  generating: number;
  complete: number;
  partial: number;
  failed: number;
  completeScenes: number;
  failedScenes: number;
  recent: Array<{
    id: number;
    docId: number;
    title: string;
    status: string;
    totalScenes: number;
    createdAt?: string | null;
  }>;
}

const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "/api";

export async function createLectureDraft(input: LectureDraftInput): Promise<LectureDetail> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 120_000);
  try {
    return await request<LectureDetail>("/lectures/draft", {
      method: "POST",
      body: JSON.stringify(input),
      signal: controller.signal,
    });
  } finally {
    clearTimeout(timer);
  }
}

export async function getLectureQuota(): Promise<LectureQuota> {
  return request<LectureQuota>("/lectures/quota");
}

export async function getLectureQuotaUsers(): Promise<LectureQuotaUser[]> {
  return request<LectureQuotaUser[]>("/admin/lectures/quota");
}

export async function updateLectureQuotaUser(
  userId: number,
  limit: number,
): Promise<LectureQuotaUser[]> {
  return request<LectureQuotaUser[]>("/admin/lectures/quota/" + userId, {
    method: "PUT",
    body: JSON.stringify({ limit }),
  });
}

export async function getLectureStats(): Promise<LectureStats> {
  return request<LectureStats>("/admin/lectures/stats");
}

export async function getLectureDetail(lectureId: number): Promise<LectureDetail> {
  return request<LectureDetail>(`/lectures/${lectureId}`);
}

export async function listLectures(docId: number): Promise<LectureSummary[]> {
  return request<LectureSummary[]>(`/lectures/list?docId=${docId}`);
}

export async function renameLecture(lectureId: number, title: string): Promise<void> {
  return request<void>(`/lectures/${lectureId}`, {
    method: "PUT",
    body: JSON.stringify({ title }),
  });
}

export async function deleteLecture(lectureId: number): Promise<void> {
  return request<void>(`/lectures/${lectureId}`, { method: "DELETE" });
}

export async function regenerateLectureScene(
  lectureId: number,
  sceneNo: number,
): Promise<LectureDetail> {
  return request<LectureDetail>(`/lectures/${lectureId}/scene/${sceneNo}/regenerate`, {
    method: "POST",
  });
}

export async function updateLectureScene(
  lectureId: number,
  sceneNo: number,
  body: Partial<{
    title: string;
    role: LectureRole;
    template: LectureTemplate;
    durationSec: number;
    visual: LectureVisual;
    narrationSegments: NarrationSegment[];
    sourceRefs: SourceRef[];
  }>,
): Promise<LectureDetail> {
  return request<LectureDetail>(`/lectures/${lectureId}/scene/${sceneNo}`, {
    method: "PUT",
    body: JSON.stringify(body),
  });
}

export async function exportLectureMarkdown(lectureId: number): Promise<string> {
  const res = await fetchWithTokenRefresh(`${BASE}/lectures/${lectureId}/export/markdown`, {
    headers: getAuthHeaders(),
  });
  if (!res.ok) throw new Error(`导出失败(${res.status})`);
  return res.text();
}

export interface LectureStreamCallbacks {
  onScene?: (event: {
    no: number;
    title: string;
    status: "COMPLETE" | "FAILED";
    error?: string;
    scene?: LectureScene;
  }) => void;
  onDone?: (result: {
    lectureId: number;
    status: LectureDetail["status"];
    totalScenes: number;
    failedScenes: number[];
  }) => void;
  onError?: (message: string) => void;
}

export function streamLectureGeneration(
  lectureId: number,
  callbacks: LectureStreamCallbacks,
): AbortController {
  const controller = new AbortController();
  const timeout = setTimeout(() => {
    controller.abort();
    callbacks.onError?.("生成超时，请稍后重试");
  }, 31 * 60_000);

  void (async () => {
    try {
      const res = await fetchWithTokenRefresh(`${BASE}/lectures/${lectureId}/stream`, {
        method: "POST",
        headers: getAuthHeaders(),
        signal: controller.signal,
      });
      if (!res.ok || !res.body) {
        if (res.status === 401) {
          callbacks.onError?.("登录已过期，请重新登录");
        } else {
          callbacks.onError?.(`生成请求失败(${res.status})`);
        }
        return;
      }
      const reader = res.body.getReader();
      let finished = false;
      for await (const { data } of parseSSEStream(reader, controller.signal)) {
        const type = data.type as string;
        if (type === "scene") {
          callbacks.onScene?.({
            no: Number(data.no),
            title: String(data.title ?? ""),
            status: (data.status === "FAILED" ? "FAILED" : "COMPLETE"),
            error: typeof data.error === "string" ? data.error : undefined,
            scene: data.scene ? (data.scene as LectureScene) : undefined,
          });
        } else if (type === "done") {
          finished = true;
          callbacks.onDone?.({
            lectureId: Number(data.lectureId),
            status: data.status as LectureDetail["status"],
            totalScenes: Number(data.totalScenes ?? 0),
            failedScenes: Array.isArray(data.failedScenes)
              ? (data.failedScenes as number[])
              : [],
          });
          return;
        } else if (type === "error") {
          finished = true;
          callbacks.onError?.(String(data.message ?? "生成失败"));
          return;
        }
      }
      if (!finished && !controller.signal.aborted) {
        callbacks.onError?.("生成流意外结束，请重试");
      }
    } catch (e) {
      if (controller.signal.aborted) return;
      callbacks.onError?.(e instanceof Error ? e.message : "网络异常");
    } finally {
      clearTimeout(timeout);
    }
  })();

  return controller;
}
