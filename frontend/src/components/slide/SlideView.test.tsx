import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { SlideView } from "./SlideView";

/**
 * SlideView 播放器组件测试 — mock fetch(api.ts 走全局 fetch) 与 mermaid 渲染。
 * 注意: iframe srcdoc 在 jsdom 内渲染能力有限, 本测试聚焦组件行为(加载/翻页/错误态)。
 */

const DETAIL = {
  id: 1,
  docId: 10,
  title: "供需曲线讲解",
  status: "COMPLETE",
  totalPages: 2,
  pages: [
    { pageIndex: 1, pageTitle: "需求曲线", status: "COMPLETE" },
    { pageIndex: 2, pageTitle: "均衡价格", status: "COMPLETE" },
  ],
};

function mockSpeech() {
  // jsdom 无 speechSynthesis, 提供桩
  Object.defineProperty(window, "speechSynthesis", {
    configurable: true,
    value: {
      speak: vi.fn(),
      cancel: vi.fn(),
      getVoices: vi.fn(() => []),
    },
  });
  Object.defineProperty(window, "SpeechSynthesisUtterance", {
    configurable: true,
    writable: true,
    value: class {
      lang = "";
      text = "";
      voice = null;
      onend: (() => void) | null = null;
      onerror: (() => void) | null = null;
      constructor(text: string) { this.text = text; }
    },
  });
}

beforeEach(() => {
  mockSpeech();
  vi.restoreAllMocks();
});

describe("SlideView", () => {
  it("loads detail and first page, renders toolbar progress", async () => {
    const fetchMock = vi.fn().mockImplementation((u: string) => {
      const url = String(u);
      const respond = (data: unknown) =>
        Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve({ code: 0, message: "ok", data }) });
      if (url.endsWith("/slides/1")) return respond(DETAIL);
      if (url.includes("/slides/1/page/1")) return respond({ htmlContent: "<h2>需求曲线</h2><p>内容</p>" });
      return Promise.reject(new Error("unexpected: " + url));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<SlideView slideId={1} />);
    expect(await screen.findByText("供需曲线讲解")).toBeInTheDocument();
    expect(screen.getByText("1 / 2")).toBeInTheDocument();
  });

  it("navigates pages on arrow keys", async () => {
    const fetchMock = vi.fn().mockImplementation((u: string) => {
      const url = String(u);
      if (url.includes("/slides/1")) {
        return Promise.resolve({
          ok: true, status: 200,
          json: () => Promise.resolve({ code: 0, message: "ok", data: DETAIL }),
        });
      }
      if (url.includes("/page/1") || url.includes("/page/2")) {
        return Promise.resolve({
          ok: true, status: 200,
          json: () => Promise.resolve({ code: 0, message: "ok", data: { htmlContent: "<h2>x</h2>" } }),
        });
      }
      return Promise.reject(new Error("unexpected: " + url));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<SlideView slideId={1} />);
    await screen.findByText("供需曲线讲解");
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/page/1"), expect.anything()));

    fireEvent.keyDown(window, { key: "ArrowRight" });
    await waitFor(() => expect(screen.getByText("2 / 2")).toBeInTheDocument());
  });

  it("shows error state when page fetch fails", async () => {
    const fetchMock = vi.fn().mockImplementation((u: string) => {
      const url = String(u);
      if (url.includes("/slides/1") && !url.includes("/page")) {
        return Promise.resolve({
          ok: true, status: 200,
          json: () => Promise.resolve({ code: 0, message: "ok", data: DETAIL }),
        });
      }
      return Promise.reject(new Error("网络错误"));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<SlideView slideId={1} />);
    expect(await screen.findByText("网络错误")).toBeInTheDocument();
    expect(screen.getByText("重试")).toBeInTheDocument();
  });

  it("shows error when detail load fails", async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.reject(new Error("加载文稿失败")));
    vi.stubGlobal("fetch", fetchMock);

    render(<SlideView slideId={1} />);
    expect(await screen.findByText("加载文稿失败")).toBeInTheDocument();
  });
});
