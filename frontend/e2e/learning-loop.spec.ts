import { test, expect, type Page, type Route } from "@playwright/test";
import { installMockApi, SESSION, TOKEN } from "./mock-api";

/**
 * A1/B1 错误深链浏览器回归（API mock，不调用真实后端/AI）：
 * 1. /source?documentId=&chunk= 切片页真实渲染、高亮目标、带上下文与返回大纲链接
 * 2. 今日提醒消费 /exam/today.suggested[0]：单 CTA，错题 href 带 errorBook=1
 * 3. /?doc=1&step=5&errorBook=1 真正进入错题本（page 写 sessionStorage，QuizView 消费）
 */

test.use({ viewport: { width: 1440, height: 900 } });

// 32 位无连字符 UUID（上传链路格式）
const DOC_UUID = "0123456789abcdef0123456789abcdef";

const SESSION_WITH_UUID = { ...SESSION, docUuid: DOC_UUID };

const CHUNKS = Array.from({ length: 6 }, (_, i) => ({
  id: 7000 + i,
  documentId: 1,
  chunkIndex: i,
  content: `切片正文第 ${i} 段：矩阵运算相关内容。`,
  tokenCount: 20,
  embeddingStatus: "DONE",
}));

const TODAY_RESPONSE = {
  dueCards: 0,
  empty: false,
  suggested: [
    {
      type: "WRONG_QUESTIONS",
      docId: 1,
      docName: "线性代数",
      step: 5,
      href: "/?doc=1&step=5&errorBook=1",
      count: 2,
      label: "重做《线性代数》中错 2 次的题目",
    },
    {
      type: "UNSTARTED_DOC",
      docId: 1,
      docName: "线性代数",
      step: 1,
      href: "/?doc=1&step=1",
      count: 1,
      label: "开始学习《线性代数》",
    },
  ],
};

const ERROR_BOOK = [
  {
    quizId: 5011,
    question: "矩阵乘法是否满足交换律？",
    options: JSON.stringify(["满足", "不满足"]),
    answer: "不满足",
    explanation: "AB 与 BA 通常不相等。",
    quizType: "SINGLE",
    errorCount: 2,
    deckId: 501,
  },
];

const JSON_HEADERS = { "Access-Control-Allow-Origin": "*" };

function ok(data: unknown) {
  return JSON.stringify({ code: 0, message: "ok", data });
}

interface Recorder {
  urls: string[];
}

/**
 * 在 installMockApi 之上覆盖特定端点（Playwright 后注册的路由优先）。
 * 未覆盖的请求 fallback 给 installMockApi 的泛路由。
 */
async function overrideEndpoints(page: Page, rec: Recorder, opts: { today: boolean }) {
  const match = (route: Route, re: RegExp, method = "GET") =>
    re.test(route.request().url()) && route.request().method() === method;

  await page.route(/\/api\/sessions(\?.*)?$/, (route) => {
    if (!match(route, /\/api\/sessions(\?.*)?$/)) return route.fallback();
    rec.urls.push(route.request().url());
    return route.fulfill({
      status: 200,
      contentType: "application/json; charset=utf-8",
      headers: JSON_HEADERS,
      body: ok([SESSION_WITH_UUID]),
    });
  });

  await page.route(/\/api\/documents\/1\/chunks(\?.*)?$/, (route) => {
    rec.urls.push(route.request().url());
    return route.fulfill({
      status: 200,
      contentType: "application/json; charset=utf-8",
      headers: JSON_HEADERS,
      body: ok(CHUNKS),
    });
  });

  await page.route(/\/api\/quizzes\/error-book\?.*$/, (route) => {
    rec.urls.push(route.request().url());
    return route.fulfill({
      status: 200,
      contentType: "application/json; charset=utf-8",
      headers: JSON_HEADERS,
      body: ok(ERROR_BOOK),
    });
  });

  // mock-api 未覆盖的已掌握列表：返回空数组（与真实后端无掌握记录一致）
  await page.route(/\/api\/quizzes\/mastered(\?.*)?$/, (route) =>
    route.fulfill({ status: 200, contentType: "application/json; charset=utf-8", headers: JSON_HEADERS, body: ok([]) }),
  );

  await page.route(/\/api\/exam\/today(\?.*)?$/, (route) => {
    rec.urls.push(route.request().url());
    return route.fulfill({
      status: 200,
      contentType: "application/json; charset=utf-8",
      headers: JSON_HEADERS,
      body: ok(opts.today ? TODAY_RESPONSE : { dueCards: 0, empty: true, suggested: [] }),
    });
  });
}

test.beforeEach(async ({ page, context }) => {
  // 不依赖外部字体网络
  await page.route(/https:\/\/fonts\.(?:googleapis|gstatic)\.com\/.*/, (route) => route.abort());

  // 非本地源的请求一律不放行（最低优先级兜底，先注册）
  await page.route((url) => url.origin !== "http://localhost:3100", (route) => route.abort());

  // 禁用首次引导；刻意不 dismiss 今日提醒，以便测试任务卡
  await page.addInitScript(() => {
    try {
      localStorage.setItem("edumerge_onboarding_done_1", "1");
      localStorage.setItem("tutor_docked", "0");
      // 已登录标记（非凭证）；真实凭证仅在 HttpOnly Cookie 中
      localStorage.setItem(
        "edumerge_user",
        JSON.stringify({ id: 1, username: "testuser", email: "test@example.com", displayName: "测试用户", role: "USER", autoPrepare: 1 }),
      );
    } catch {
      /* ignore */
    }
  });

  // 模拟登录：仅通过 HttpOnly Cookie 携带 token（与生产一致，JS 不可读）
  await context.addCookies([
    { name: "edumerge_token", value: TOKEN, domain: "localhost", path: "/", httpOnly: true, sameSite: "Lax" },
  ]);
});

test.describe("A1/B1 错误深链回归（API mock）", () => {
  test("/source 深链渲染切片、高亮目标、带上下文与返回大纲", async ({ page }) => {
    await installMockApi(page);
    const rec: Recorder = { urls: [] };
    await overrideEndpoints(page, rec, { today: false });

    await page.goto(`/source?documentId=${DOC_UUID}&chunk=3`);

    const target = page.locator("#source-target");
    await expect(target).toBeVisible();
    await expect(target).toHaveAttribute("data-chunk-index", "3");
    await expect(target).toHaveAttribute("aria-current", "true");
    await expect(target).toContainText("切片正文第 3 段");

    // 上下文：前后相邻切片可见，且不是目标
    await expect(page.locator('section[data-chunk-index="2"]')).toContainText("切片正文第 2 段");
    await expect(page.locator('section[data-chunk-index="4"]')).toContainText("切片正文第 4 段");
    await expect(page.locator('section[data-chunk-index="0"]')).toHaveCount(0);

    // 章节面包屑来自大纲（chunk 3 落在 s1「矩阵与行列式」›「矩阵乘法」区间 0..2 之外，应为 s1）
    await expect(page.getByText("矩阵与行列式", { exact: true })).toBeVisible();
    await expect(page.getByText("第 3 段 · 共 6 段")).toBeVisible();

    // 返回大纲链接
    const back = page.getByRole("link", { name: "返回大纲" });
    await expect(back).toHaveAttribute("href", "/?doc=1&step=1");

    expect(rec.urls.some((u) => u.includes("/documents/1/chunks"))).toBe(true);
  });

  test("今日提醒只展示 suggested[0] 的单个 CTA，错题 href 带 errorBook=1", async ({ page }) => {
    await installMockApi(page);
    const rec: Recorder = { urls: [] };
    await overrideEndpoints(page, rec, { today: true });

    await page.goto("/");

    const cta = page.getByRole("link", { name: "去重练" });
    await expect(cta).toBeVisible();
    await expect(cta).toHaveCount(1);
    await expect(cta).toHaveAttribute("href", "/?doc=1&step=5&errorBook=1");
    await expect(page.getByText("重做《线性代数》中错 2 次的题目")).toBeVisible();

    // suggested[1] 不得被展示为第二个入口
    await expect(page.getByText("开始学习《线性代数》")).toHaveCount(0);
    await expect(page.getByRole("link", { name: "去开始" })).toHaveCount(0);

    // 点击 CTA 进入错题本（端到端）
    await cta.click();
    await expect(page.getByText("错题本", { exact: true }).first()).toBeVisible();
    await expect(page.getByText("矩阵乘法是否满足交换律？")).toBeVisible();
    expect(rec.urls.some((u) => u.includes("/quizzes/error-book?docId=1"))).toBe(true);
  });

  test("/?doc=1&step=5&errorBook=1 直达错题本而非测验列表", async ({ page }) => {
    await installMockApi(page);
    const rec: Recorder = { urls: [] };
    await overrideEndpoints(page, rec, { today: false });

    await page.goto("/?doc=1&step=5&errorBook=1");

    // 错题本视图专有标记（HeaderBar 计数 + 每题错误次数），区别于测验列表
    await expect(page.getByText("错题本", { exact: true }).first()).toBeVisible();
    await expect(page.getByText("1 道错题")).toBeVisible();
    await expect(page.getByText("错误 2 次")).toBeVisible();
    await expect(page.getByText("矩阵乘法是否满足交换律？")).toBeVisible();
    expect(rec.urls.some((u) => u.includes("/quizzes/error-book?docId=1"))).toBe(true);

    // sessionStorage 一次性消费
    expect(await page.evaluate(() => sessionStorage.getItem("edumerge_open_error_book"))).toBeNull();
    // URL 已被清理，防刷新重复触发
    await expect(page).toHaveURL((u) => u.search === "");
  });
});
