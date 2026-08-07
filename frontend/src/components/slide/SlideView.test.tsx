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

  it("shows generating placeholder when page returns GENERATING status", async () => {
    const fetchMock = vi.fn().mockImplementation((u: string) => {
      const url = String(u);
      const respond = (data: unknown) =>
        Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve({ code: 0, message: "ok", data }) });
      if (url.endsWith("/slides/2")) {
        return respond({ ...DETAIL, id: 2, totalPages: 2 });
      }
      if (url.includes("/page/1")) {
        // 生成中契约: 后端返回 status=GENERATING + 空 htmlContent
        return respond({ pageIndex: 1, pageTitle: "", htmlContent: "", status: "GENERATING", message: "该页正在生成中" });
      }
      if (url.includes("/page/2")) {
        return respond({ htmlContent: "<h2>均衡价格</h2>" });
      }
      return Promise.reject(new Error("unexpected: " + url));
    });
    vi.stubGlobal("fetch", fetchMock);

    render(<SlideView slideId={2} />);
    // 未生成页显示"该页正在生成中"而非误导的"该页内容不可用"
    expect(await screen.findByText("该页正在生成中")).toBeInTheDocument();
    expect(screen.queryByText("该页内容不可用")).not.toBeInTheDocument();
  });

  it("does not write stale page cache when slideId switches quickly", async () => {
    const DETAIL2 = { ...DETAIL, id: 2, title: "文稿2" };
    const fetchMock = vi.fn().mockImplementation((u: string) => {
      const url = String(u);
      const respond = (data: unknown) =>
        Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve({ code: 0, message: "ok", data }) });
      if (url.endsWith("/slides/1")) return respond(DETAIL);
      if (url.endsWith("/slides/2")) return respond(DETAIL2);
      if (url.includes("/slides/1/page/1")) {
        // 旧文稿的在途响应慢于切换
        return new Promise((resolve) => setTimeout(() => resolve({
          ok: true, status: 200,
          json: () => Promise.resolve({ code: 0, message: "ok", data: { htmlContent: "<h2>旧文稿的页</h2>" } }),
        }), 80));
      }
      if (url.includes("/slides/2/page/1")) {
        return respond({ htmlContent: "<h2>新文稿的页</h2>" });
      }
      return Promise.reject(new Error("unexpected: " + url));
    });
    vi.stubGlobal("fetch", fetchMock);

    const { rerender } = render(<SlideView slideId={1} />);
    await screen.findByText("供需曲线讲解");
    rerender(<SlideView slideId={2} />);
    await screen.findByText("文稿2");

    // 等旧响应到达: 守卫应阻止其写入新文稿缓存
    await new Promise((r) => setTimeout(r, 150));
    expect(screen.queryByText("旧文稿的页")).not.toBeInTheDocument();
  });

  it("stops speech synthesis on unmount", async () => {
    const fetchMock = vi.fn().mockImplementation((u: string) => {
      const url = String(u);
      const respond = (data: unknown) =>
        Promise.resolve({ ok: true, status: 200, json: () => Promise.resolve({ code: 0, message: "ok", data }) });
      if (url.includes("/slides/1") && !url.includes("/page")) return respond(DETAIL);
      if (url.includes("/page/1")) {
        return respond({ htmlContent: "<h2>需求曲线</h2><div class=\"narration\" hidden>旁白文本</div>" });
      }
      return Promise.reject(new Error("unexpected: " + url));
    });
    vi.stubGlobal("fetch", fetchMock);

    const { unmount } = render(<SlideView slideId={1} />);
    await screen.findByText("供需曲线讲解");
    // 等待页面加载完成(iframe 渲染在 jsdom 受限, 仅验证取消链路)
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/page/1"), expect.anything()));

    // 触发朗读
    const speakBtn = screen.getByLabelText("讲解朗读");
    fireEvent.click(speakBtn);
    expect(window.speechSynthesis.speak).toHaveBeenCalled();

    unmount();
    expect(window.speechSynthesis.cancel).toHaveBeenCalled();
  });
});
