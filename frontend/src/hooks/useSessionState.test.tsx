import { describe, it, expect, vi, beforeEach } from "vitest";
import { act, renderHook } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { useSessionState } from "./useSessionState";

vi.mock("@/lib/api", () => ({
  listSessions: vi.fn(),
  deleteDocument: vi.fn(),
  retryDocument: vi.fn(),
  renameDocument: vi.fn(),
}));

vi.mock("sonner", () => ({
  toast: { error: vi.fn(), success: vi.fn(), info: vi.fn() },
}));

import type { SessionRecord } from "@/lib/api";

const session = (id: number): SessionRecord => ({
  id,
  docId: id * 10,
  docUuid: null,
  title: `doc-${id}`,
  status: "ACTIVE",
  fileName: `doc-${id}.pdf`,
  fileType: "pdf",
  docStatus: "COMPLETED",
  chunkCount: 1,
  vectorCount: 1,
  pageCount: 1,
  folderId: null,
  createdAt: "2026-01-01T00:00:00Z",
});

function wrapper({ children }: { children: ReactNode }) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: Infinity } },
  });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

/** 这些用例只验证缓存写入语义，不触发会话列表请求 */
const renderSessionState = () =>
  renderHook(() => useSessionState(undefined, false), { wrapper });

describe("useSessionState", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("updateSessionCache 写入当前激活会话", () => {
    const { result } = renderSessionState();

    act(() => {
      result.current.setActiveSession(session(1));
    });
    act(() => {
      result.current.updateSessionCache({ noteGenerating: true });
    });

    expect(result.current.sessionCache.get(1)?.noteGenerating).toBe(true);
  });

  it("updateSessionCacheFor 按显式 sessionId 写入，不受当前激活会话影响", () => {
    const { result } = renderSessionState();

    // 用户在文档 A 的生成任务进行中切到了文档 B
    act(() => {
      result.current.setActiveSession(session(2));
    });

    // A 的异步完成回调仍应写回 A，而不是 B
    act(() => {
      result.current.updateSessionCacheFor(1, (prev) => ({
        noteGenerating: false,
        completedSteps: new Set([...(prev.completedSteps ?? []), 2]),
      }));
    });

    expect(result.current.sessionCache.get(1)?.noteGenerating).toBe(false);
    expect(result.current.sessionCache.get(1)?.completedSteps?.has(2)).toBe(true);
    expect(result.current.sessionCache.get(2)).toBeUndefined();
  });

  it("updateSessionCacheFor 在 sessionId 为空时静默忽略", () => {
    const { result } = renderSessionState();

    act(() => {
      result.current.updateSessionCacheFor(null, { noteGenerating: true });
    });

    expect(result.current.sessionCache.size).toBe(0);
  });
});
