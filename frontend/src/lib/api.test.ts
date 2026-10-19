import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { request } from "./api";

function jsonResponse(status: number, body: unknown): Response {
  return {
    status,
    ok: status >= 200 && status < 300,
    json: async () => body,
    text: async () => JSON.stringify(body),
  } as Response;
}

describe("request", () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("401 时用 refresh token 换新 token 并重放原请求", async () => {
    localStorage.setItem("edumerge_token", "old-token");
    localStorage.setItem("edumerge_refresh_token", "refresh-token");

    const fetchMock = vi
      .fn()
      // 原请求 401
      .mockResolvedValueOnce(jsonResponse(401, { message: "unauthorized" }))
      // refresh 成功
      .mockResolvedValueOnce(
        jsonResponse(200, {
          code: 0,
          data: {
            token: "new-token",
            refreshToken: "new-refresh-token",
            user: { id: 1, username: "testuser", email: "t@example.com", displayName: "Test" },
          },
        }),
      )
      // 重放成功
      .mockResolvedValueOnce(jsonResponse(200, { code: 0, data: [{ id: 1 }] }));

    vi.stubGlobal("fetch", fetchMock);

    await expect(request<{ id: number }[]>("/sessions")).resolves.toEqual([{ id: 1 }]);

    expect(fetchMock).toHaveBeenCalledTimes(3);
    const retryInit = fetchMock.mock.calls[2][1] as RequestInit;
    expect((retryInit.headers as Record<string, string>).Authorization).toBe("Bearer new-token");
    expect(localStorage.getItem("edumerge_token")).toBe("new-token");
    expect(localStorage.getItem("edumerge_refresh_token")).toBe("new-refresh-token");
  });

  it("HTTP 2xx 但业务 code 非 0 时抛出后端 message", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValueOnce(jsonResponse(200, { code: 40001, message: "文档不存在" })),
    );

    await expect(request("/documents/404")).rejects.toThrow("文档不存在");
  });

  it("非 2xx 响应优先使用后端 message", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValueOnce(jsonResponse(500, { code: 500, message: "服务开小差了" })),
    );

    await expect(request("/boom")).rejects.toThrow("服务开小差了");
  });
});
