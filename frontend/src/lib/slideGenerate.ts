/**
 * 演示文稿流式生成 — 封装 POST /slides/stream 的 SSE 消费。
 * 复用 lib/sse.parseSSEStream; 事件: outline → page 逐页 → done / error。
 */
import { parseSSEStream } from "./sse";
import { getAuthHeaders } from "./api";

export interface SlideGenerateParams {
  docId: number;
  title?: string;
  sectionId?: number;
  sectionContext?: string;
  startChunk?: number;
  endChunk?: number;
  studyMode?: string;
  examTrack?: string;
}

export interface OutlinePageItem {
  no: number;
  title: string;
}

export interface SlidePageEventData {
  no: number;
  title: string;
  status: "OK" | "FAILED";
  error?: string;
}

export interface SlideDoneData {
  slideId: number;
  status: string;
  totalPages: number;
  failedPages: number[];
}

export interface SlideGenerateCallbacks {
  onOutline?: (slideId: number, pages: OutlinePageItem[]) => void;
  onPage?: (evt: SlidePageEventData) => void;
  onDone?: (result: SlideDoneData) => void;
  onError?: (message: string) => void;
}

/** 流式生成演示文稿, 返回 AbortController 供取消 */
export function generateSlideStream(
  params: SlideGenerateParams,
  callbacks: SlideGenerateCallbacks,
): AbortController {
  const controller = new AbortController();
  const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "/api";
  const qs = new URLSearchParams();
  qs.set("docId", String(params.docId));
  if (params.sectionId) qs.set("sectionId", String(params.sectionId));
  if (params.title) qs.set("title", params.title);
  if (params.sectionContext) qs.set("sectionContext", params.sectionContext);
  if (params.startChunk != null) qs.set("startChunk", String(params.startChunk));
  if (params.endChunk != null) qs.set("endChunk", String(params.endChunk));
  if (params.studyMode) qs.set("studyMode", params.studyMode);
  if (params.examTrack) qs.set("examTrack", params.examTrack);

  void (async () => {
    try {
      const res = await fetch(`${BASE}/slides/stream?${qs.toString()}`, {
        method: "POST",
        headers: getAuthHeaders(),
        signal: controller.signal,
      });
      if (!res.ok || !res.body) {
        callbacks.onError?.(`生成请求失败(${res.status})`);
        return;
      }
      const reader = res.body.getReader();
      for await (const { data } of parseSSEStream(reader, controller.signal)) {
        const type = data.type as string;
        if (type === "outline") {
          callbacks.onOutline?.(
            typeof data.slideId === "number" ? data.slideId : 0,
            (data.pages as OutlinePageItem[]) ?? [],
          );
        } else if (type === "page") {
          callbacks.onPage?.(data as unknown as SlidePageEventData);
        } else if (type === "done") {
          callbacks.onDone?.(data as unknown as SlideDoneData);
          return;
        } else if (type === "error") {
          callbacks.onError?.(String(data.message ?? "生成失败"));
          return;
        }
      }
    } catch (e) {
      if (controller.signal.aborted) return; // 用户取消, 静默
      callbacks.onError?.(e instanceof Error ? e.message : "网络异常");
    }
  })();

  return controller;
}

/** 重试失败页(POST /slides/{id}/retry), 返回更新后的文稿详情 */
export async function retrySlideFailedPages(
  slideId: number,
  params: Omit<SlideGenerateParams, "docId">,
  pageIndexes?: number[],
): Promise<{ slideId: number; status: string; failedPages: number[] }> {
  const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "/api";
  const res = await fetch(`${BASE}/slides/${slideId}/retry`, {
    method: "POST",
    headers: getAuthHeaders(),
    body: JSON.stringify({
      ...(pageIndexes && pageIndexes.length > 0 ? { pageIndexes } : {}),
      ...(params.sectionContext ? { sectionContext: params.sectionContext } : {}),
      ...(params.startChunk != null ? { startChunk: params.startChunk } : {}),
      ...(params.endChunk != null ? { endChunk: params.endChunk } : {}),
      ...(params.studyMode ? { studyMode: params.studyMode } : {}),
      ...(params.examTrack ? { examTrack: params.examTrack } : {}),
    }),
  });
  if (!res.ok) throw new Error(`重试请求失败(${res.status})`);
  const body = (await res.json()) as { code: number; data?: unknown };
  if (body.code !== 0) throw new Error("重试失败");
  return body.data as { slideId: number; status: string; failedPages: number[] };
}
