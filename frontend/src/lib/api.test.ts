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

  it("401 时用 HttpOnly refresh cookie 换新 cookie 并重放原请求", async () => {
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
    const refreshInit = fetchMock.mock.calls[1][1] as RequestInit;
    expect(refreshInit.credentials).toBe("same-origin");
    expect(refreshInit.body).toBe("{}");
    const retryInit = fetchMock.mock.calls[2][1] as RequestInit;
    expect((retryInit.headers as Record<string, string>).Authorization).toBeUndefined();
    expect(retryInit.credentials).toBe("same-origin");
    expect(localStorage.getItem("edumerge_token")).toBeNull();
    expect(sessionStorage.getItem("edumerge_token")).toBeNull();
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
