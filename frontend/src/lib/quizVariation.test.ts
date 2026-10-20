import { describe, it, expect, vi, beforeEach } from "vitest";

const requestMock = vi.fn();
vi.mock("@/lib/api", () => ({ request: (...args: unknown[]) => requestMock(...args) }));

import {
  buildVariationBody,
  generateQuizVariations,
  variationDeckId,
  VARIATION_TIMEOUT_MS,
} from "./quizVariation";

describe("quizVariation", () => {
  beforeEach(() => requestMock.mockReset());

  it("变式请求体只包含 docId / errorQuizIds / variateFromErrors，不携带客户端可信字段", () => {
    const body = buildVariationBody({ docId: 12, errorQuizIds: [3, 4] });
    expect(body).toEqual({ docId: "12", variateFromErrors: true, errorQuizIds: [3, 4] });
    expect(body).not.toHaveProperty("docUuid");
    expect(body).not.toHaveProperty("sessionId");
    expect(body).not.toHaveProperty("sectionContext");
    expect(body).not.toHaveProperty("startChunk");
  });

  it("省略 errorQuizIds 时交由服务端自动选择", () => {
    expect(buildVariationBody({ docId: 1 })).toEqual({ docId: "1", variateFromErrors: true });
  });

  it("generateQuizVariations 走 /quizzes/generate，使用 290s 超时并透传 signal", async () => {
    requestMock.mockResolvedValueOnce([]);
    const controller = new AbortController();
    await generateQuizVariations({ docId: 5, errorQuizIds: [9], signal: controller.signal });
    expect(requestMock).toHaveBeenCalledTimes(1);
    const [url, options, timeout] = requestMock.mock.calls[0];
    expect(url).toBe("/quizzes/generate");
    expect(options.method).toBe("POST");
    expect(options.signal).toBe(controller.signal);
    expect(JSON.parse(options.body)).toEqual({ docId: "5", variateFromErrors: true, errorQuizIds: [9] });
    expect(timeout).toBe(VARIATION_TIMEOUT_MS);
    expect(VARIATION_TIMEOUT_MS).toBe(290_000);
  });

  it("variationDeckId 取批次内题目的卡组 ID，缺失时返回 null", () => {
    expect(variationDeckId([{ id: 1, question: "a", options: [], answer: "A", deckId: 77 }])).toBe(77);
    expect(variationDeckId([{ id: 1, question: "a", options: [], answer: "A" }])).toBeNull();
    expect(variationDeckId([])).toBeNull();
  });
});
