import { describe, expect, it, vi } from "vitest";
import { fetchWithTokenRefresh } from "./api";
import { streamLectureGeneration } from "./lecture";

vi.mock("./api", () => ({
  fetchWithTokenRefresh: vi.fn(),
  getAuthHeaders: vi.fn(() => ({ "Content-Type": "application/json" })),
  request: vi.fn(),
}));

function sseResponse(payloads: Record<string, unknown>[]): Response {
  const encoder = new TextEncoder();
  const body = new ReadableStream({
    start(controller) {
      for (const payload of payloads) {
        controller.enqueue(encoder.encode(`data: ${JSON.stringify(payload)}\n\n`));
      }
      controller.close();
    },
  });
  return { ok: true, status: 200, body } as unknown as Response;
}

describe("streamLectureGeneration", () => {
  it("forwards scene and done events from the SSE stream", async () => {
    vi.mocked(fetchWithTokenRefresh).mockResolvedValue(sseResponse([
      {
        type: "scene",
        no: 1,
        title: "Scene 1",
        status: "COMPLETE",
        scene: {
          sceneNo: 1,
          title: "Scene 1",
          role: "concept",
          template: "concept",
          durationSec: 45,
          status: "COMPLETE",
          visual: { headline: "Concept" },
          narrationSegments: [],
          sourceRefs: [],
        },
      },
      {
        type: "done",
        lectureId: 1,
        status: "COMPLETE",
        totalScenes: 1,
        failedScenes: [],
      },
    ]));

    const onScene = vi.fn();
    const onDone = vi.fn();
    const onError = vi.fn();
    const finished = new Promise<void>((resolve, reject) => {
      onDone.mockImplementation(() => resolve());
      onError.mockImplementation((message: string) => reject(new Error(message)));
    });

    streamLectureGeneration(1, { onScene, onDone, onError });
    await finished;

    expect(onScene).toHaveBeenCalledWith(
      expect.objectContaining({
        no: 1,
        status: "COMPLETE",
        scene: expect.objectContaining({ sceneNo: 1, template: "concept" }),
      }),
    );
    expect(onDone).toHaveBeenCalledWith({
      lectureId: 1,
      status: "COMPLETE",
      totalScenes: 1,
      failedScenes: [],
    });
    expect(onError).not.toHaveBeenCalled();
  });

  it("reports an HTTP error when the stream request is not ok", async () => {
    vi.mocked(fetchWithTokenRefresh).mockResolvedValue({
      ok: false,
      status: 500,
      body: null,
    } as unknown as Response);

    const onError = vi.fn();
    const finished = new Promise<void>((resolve, reject) => {
      onError.mockImplementation((message: string) => {
        try {
          expect(message).toBe("生成请求失败(500)");
          resolve();
        } catch (error) {
          reject(error);
        }
      });
    });

    streamLectureGeneration(1, { onError });
    await finished;
  });
});
