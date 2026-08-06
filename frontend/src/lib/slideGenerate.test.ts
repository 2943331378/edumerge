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
});
