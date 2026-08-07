import { describe, it, expect, vi, beforeEach } from "vitest";
import { generateSlideStream } from "./slideGenerate";

/**
 * 演示文稿 SSE 生成封装测试 — mock fetch 返回流式响应, 验证事件回调按序触发。
 */

function mockFetchWithEvents(events: Record<string, unknown>[], doneEvent?: Record<string, unknown>) {
  const encoder = new TextEncoder();
  const chunks: Uint8Array[] = [];
  for (const evt of events) {
    chunks.push(encoder.encode(`data: ${JSON.stringify(evt)}\n\n`));
  }
  if (doneEvent) chunks.push(encoder.encode(`data: ${JSON.stringify(doneEvent)}\n\n`));
  chunks.push(encoder.encode("data: [DONE]\n\n"));
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const c of chunks) controller.enqueue(c);
      controller.close();
    },
  });
  vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(stream, { status: 200 })));
}

beforeEach(() => {
  vi.unstubAllGlobals();
});

describe("generateSlideStream", () => {
  it("fires outline/page/done callbacks in order", async () => {
    mockFetchWithEvents(
      [
        { type: "outline", slideId: 7, pages: [{ no: 1, title: "概念引入" }, { no: 2, title: "核心定义" }] },
        { type: "page", no: 1, title: "概念引入", status: "OK" },
        { type: "page", no: 2, title: "核心定义", status: "FAILED", error: "模型输出不合规" },
      ],
      { type: "done", slideId: 7, status: "PARTIAL", totalPages: 2, failedPages: [2] },
    );

    const outlineSeen: unknown[] = [];
    const pagesSeen: unknown[] = [];
    const doneSeen: unknown[] = [];
    const controller = generateSlideStream(
      { docId: 1 },
      {
        onOutline: (slideId, p) => outlineSeen.push({ slideId, p }),
        onPage: (p) => pagesSeen.push(p),
        onDone: (d) => doneSeen.push(d),
      },
    );

    await new Promise((r) => setTimeout(r, 30));
    controller.abort();

    expect(outlineSeen).toHaveLength(1);
    expect(outlineSeen[0]).toMatchObject({ slideId: 7 });
    expect((outlineSeen[0] as { p: { length: number } }).p.length).toBe(2);
    expect(pagesSeen).toHaveLength(2);
    expect(pagesSeen[0]).toMatchObject({ no: 1, status: "OK" });
    expect(pagesSeen[1]).toMatchObject({ no: 2, status: "FAILED" });
    expect(doneSeen).toHaveLength(1);
    expect(doneSeen[0]).toMatchObject({ slideId: 7, failedPages: [2] });
  });

  it("fires onError when server sends error event", async () => {
    mockFetchWithEvents([{ type: "error", message: "模型超时" }]);

    const errors: string[] = [];
    const controller = generateSlideStream({ docId: 1 }, { onError: (m) => errors.push(m) });

    await new Promise((r) => setTimeout(r, 30));
    controller.abort();

    expect(errors).toEqual(["模型超时"]);
  });

  it("fires onError when fetch rejects", async () => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new Error("网络断开")));

    const errors: string[] = [];
    const controller = generateSlideStream({ docId: 1 }, { onError: (m) => errors.push(m) });

    await new Promise((r) => setTimeout(r, 30));
    controller.abort();

    expect(errors).toEqual(["网络断开"]);
  });

  it("fires onError when stream closes without done/error", async () => {
    // 流正常关闭但未发 done/error/[DONE](代理超时/连接中断): 面板不得永久卡在"生成中"
    const encoder = new TextEncoder();
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode(`data: ${JSON.stringify({ type: "outline", slideId: 7, pages: [] })}\n\n`));
        controller.close(); // 静默关闭
      },
    });
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(stream, { status: 200 })));

    const errors: string[] = [];
    const controller = generateSlideStream({ docId: 1 }, { onError: (m) => errors.push(m) });

    await new Promise((r) => setTimeout(r, 30));
    controller.abort();

    expect(errors).toEqual(["生成流意外结束，请重试"]);
  });

  it("fires timeout error after SLIDE_GENERATE_TIMEOUT_MS", async () => {
    vi.useFakeTimers();
    try {
      // 流永不结束: 后端卡死/代理挂起
      const stream = new ReadableStream<Uint8Array>({});
      vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response(stream, { status: 200 })));

      const errors: string[] = [];
      generateSlideStream({ docId: 1 }, { onError: (m) => errors.push(m) });

      await vi.advanceTimersByTimeAsync(11 * 60 * 1000); // 推进到总超时
      await Promise.resolve();

      expect(errors).toEqual(["生成超时，请稍后重试"]);
    } finally {
      vi.useRealTimers();
    }
  });

  it("fires login-expired when 401 and refresh fails", async () => {
    vi.stubGlobal("fetch", vi.fn()
      .mockResolvedValueOnce(new Response(null, { status: 401 })) // /slides/stream
      .mockResolvedValueOnce(new Response(JSON.stringify({ code: 1, message: "refresh invalid" }), { status: 200 }))); // /auth/refresh

    const errors: string[] = [];
    const controller = generateSlideStream({ docId: 1 }, { onError: (m) => errors.push(m) });

    await new Promise((r) => setTimeout(r, 30));
    controller.abort();

    expect(errors).toEqual(["登录已过期，请重新登录"]);
  });

  it("retries after 401 when refresh succeeds", async () => {
    localStorage.setItem("edumerge_refresh_token", "stale-rt");
    const encoder = new TextEncoder();
    const okStream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(encoder.encode(`data: ${JSON.stringify({ type: "done", slideId: 9, status: "COMPLETE", totalPages: 2, failedPages: [] })}\n\n`));
        controller.enqueue(encoder.encode("data: [DONE]\n\n"));
        controller.close();
      },
    });
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(null, { status: 401 })) // 首次 /slides/stream
      .mockResolvedValueOnce(new Response(JSON.stringify({
        code: 0,
        data: { token: "new-token", refreshToken: "new-rt", user: { id: 1 } },
      }), { status: 200 })) // /auth/refresh
      .mockResolvedValueOnce(new Response(okStream, { status: 200 })); // 带新 token 重放
    vi.stubGlobal("fetch", fetchMock);

    const doneSeen: unknown[] = [];
    const errors: string[] = [];
    const controller = generateSlideStream(
      { docId: 1 },
      { onDone: (d) => doneSeen.push(d), onError: (m) => errors.push(m) },
    );

    await new Promise((r) => setTimeout(r, 30));
    controller.abort();

    expect(doneSeen).toHaveLength(1);
    expect((doneSeen[0] as { slideId: number }).slideId).toBe(9);
    expect(errors).toHaveLength(0);
    expect(fetchMock).toHaveBeenCalledTimes(3); // stream(401) + refresh + stream(重放)
    localStorage.removeItem("edumerge_refresh_token");
  });
});
