/**
 * 演示文稿流式生成 — 封装 POST /slides/stream 的 SSE 消费。
 * 复用 lib/sse.parseSSEStream; 事件: outline → page 逐页 → done / error。
 */
import { parseSSEStream } from "./sse";
import { fetchWithTokenRefresh, getAuthHeaders, request } from "./api";

/** 演示文稿功能开关（后端 app.slides.enabled）— 前端据此显隐生成入口 */
export function getSlidesFeature(): Promise<{ enabled: boolean }> {
  return request<{ enabled: boolean }>("/slides/feature");
}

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

/** 生成总超时(后端 emitter 600s, 前端留余量; 超时强制失败而非永久转圈) */
const SLIDE_GENERATE_TIMEOUT_MS = 11 * 60_000;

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

  let finished = false; // done/error 已收到

  void (async () => {
    const timer = setTimeout(() => {
      // 超时已单独报错; abort 引发的 AbortError 由 catch 静默(aborted 分支)
      controller.abort();
      callbacks.onError?.("生成超时，请稍后重试");
    }, SLIDE_GENERATE_TIMEOUT_MS);
    try {
      const res = await fetchWithTokenRefresh(`${BASE}/slides/stream?${qs.toString()}`, {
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
          finished = true;
          callbacks.onDone?.(data as unknown as SlideDoneData);
          return;
        } else if (type === "error") {
          finished = true;
          callbacks.onError?.(String(data.message ?? "生成失败"));
          return;
        }
      }
      // 流正常关闭但未收到 done/error(代理超时/连接中断) — 按失败处理, 避免面板永久卡在"生成中"
      if (!finished && !controller.signal.aborted) {
        callbacks.onError?.("生成流意外结束，请重试");
      }
    } catch (e) {
      if (controller.signal.aborted) return; // 用户取消或超时 abort, 均已按既定路径处理
      callbacks.onError?.(e instanceof Error ? e.message : "网络异常");
    } finally {
      clearTimeout(timer);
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
  // retry 端点是同步单页 LLM 生成(30-60s), 不能走 request() 的 30s 超时 — 用带 401 刷新的裸 fetch
  const res = await fetchWithTokenRefresh(`${BASE}/slides/${slideId}/retry`, {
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
  if (res.status === 401) throw new Error("登录已过期，请重新登录");
  const body = (await res.json().catch(() => null)) as { code: number; message?: string; data?: unknown } | null;
  if (!res.ok) {
    // 展示后端 message(如 404 页码不存在/409 生成中), 无则回退状态码
    throw new Error(body?.message ?? `重试请求失败(${res.status})`);
  }
  if (body?.code !== 0) throw new Error(body?.message ?? "重试失败");
  return body.data as { slideId: number; status: string; failedPages: number[] };
}
