import { test, expect } from "@playwright/test";
import { installMockApi, type MockApiState } from "./mock-api";

test.use({ viewport: { width: 1440, height: 900 } });

test.beforeEach(async ({ page }) => {
  // E2E 不依赖外部字体网络：拦截 Google Fonts，避免 CI 网络波动拖慢 hydration
  await page.route(/https:\/\/fonts\.(?:googleapis|gstatic)\.com\/.*/, (route) => route.abort());

  // 关闭首次登录引导/今日提醒，避免浮层干扰主链路断言
  await page.addInitScript(() => {
    try {
      localStorage.setItem("edumerge_onboarding_done_1", "1");
      const now = new Date();
      const day = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
      localStorage.setItem("edumerge_today_action_dismissed", day);
      localStorage.setItem("tutor_docked", "0");
    } catch {
      // about:blank 等无 storage 的场景忽略
    }
  });
});

async function login(page: import("@playwright/test").Page) {
  const response = await page.goto("/login");
  expect(response?.headers()["content-security-policy"]).toContain("frame-ancestors 'none'");
  // dev 服务器按需编译：等 hydration 完成，避免点击落到原生 form submit（GET /login?username=...）
  await page.waitForLoadState("networkidle");
  await page.locator("#login-username").fill("testuser");
  await page.locator("#login-password").fill("test123");
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await expect(page.getByRole("heading", { name: "上传一份讲义，开始像读书一样学习" })).toBeVisible();
}

async function uploadDocument(page: import("@playwright/test").Page) {
  const input = page.locator('label:has-text("拖拽文件到此处") input[type="file"]');
  await input.setInputFiles({
    name: "线性代数.md",
    mimeType: "text/markdown",
    buffer: Buffer.from("# 线性代数\n\n矩阵乘法不满足交换律。"),
  });
  await expect(page.getByText("矩阵与行列式").first()).toBeVisible();
}

async function openStep(page: import("@playwright/test").Page, step: number, label: string) {
  const expand = page.getByTitle("展开学习路径");
  if (await expand.isVisible().catch(() => false)) {
    await expand.click();
  }
  await page.getByRole("button", { name: `步骤 ${step}：${label}` }).click();
}

test.describe("学习工作区主链路（API mock）", () => {
  test("登录并上传文档后进入大纲", async ({ page }) => {
    const state: MockApiState = await installMockApi(page);

    await login(page);
    expect(state.uploaded).toBe(false);
    // token 只存在于 HttpOnly Cookie，JS 既读不到也不应写入 localStorage
    expect(await page.evaluate(() => localStorage.getItem("edumerge_token"))).toBeNull();
    expect(await page.evaluate(() => document.cookie)).not.toContain("edumerge_token");

    await uploadDocument(page);

    expect(state.uploaded).toBe(true);
    await expect(page.getByText("向量空间")).toBeVisible();
    await expect(page.getByText("线性代数.md").first()).toBeVisible();

    // 刷新后仅凭 HttpOnly Cookie 恢复登录态
    await page.reload();
    await expect(page.getByText("矩阵与行列式").first()).toBeVisible();

    // Overlay 原语：? 打开快捷键帮助，Esc 关闭
    await page.keyboard.press("?");
    await expect(page.getByRole("dialog", { name: "键盘快捷键" })).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("dialog", { name: "键盘快捷键" })).toBeHidden();
  });

  test("生成笔记 → 闪卡 → 完成测验", async ({ page }) => {
    const state = await installMockApi(page);

    await login(page);
    await uploadDocument(page);

    // ── 生成笔记 ──
    await page.getByRole("button", { name: "生成笔记", exact: true }).click();
    await page.getByRole("button", { name: /一键生成学习笔记/ }).click();

    await expect(page.getByText("笔记已生成")).toBeVisible({ timeout: 30_000 });
    expect(state.noteGenerated).toBe(true);

    await page.getByRole("button", { name: "开始阅读笔记" }).click();
    await expect(page.getByText(/矩阵乘法不满足交换律/)).toBeVisible();

    // ── 生成闪卡并进入复习 ──
    await openStep(page, 4, "练卡片");
    await expect(page.getByText("尚无学习卡片组")).toBeVisible();
    await page.getByRole("button", { name: /一键生成学习任务/ }).click();

    await expect(page.getByText("卡片已生成")).toBeVisible({ timeout: 30_000 });
    expect(state.flashcardsGenerated).toBe(true);

    await page.getByRole("button", { name: "开始复习" }).click();
    await expect(page.getByText("矩阵乘法满足交换律吗？")).toBeVisible();

    // ── 生成测验并作答 ──
    await openStep(page, 5, "做测验");
    await expect(page.getByText("尚无测试题组")).toBeVisible();
    await page.getByRole("button", { name: /一键生成学习任务/ }).click();

    await expect(page.getByText("测验已生成")).toBeVisible({ timeout: 30_000 });
    expect(state.quizGenerated).toBe(true);

    await page.getByRole("button", { name: "开始作答" }).click();
    await expect(page.getByText("矩阵乘法是否满足交换律？")).toBeVisible();
    await page.getByRole("button", { name: /不满足/ }).click();
    await page.getByRole("button", { name: "提交答案" }).click();

    await expect(page.getByText("测验完成")).toBeVisible();
    await expect(page.getByText(/答对 1\/1/)).toBeVisible();
    expect(state.quizAttempts).toBe(1);
  });

  test("过期 Cookie 不会造成登录重定向循环", async ({ page, context }) => {
    // exp=1600000000（2020 年）的 JWT，仅用于验证代理的过期判断
    await context.addCookies([
      {
        name: "edumerge_token",
        value: "eyJhbGciOiJub25lIn0.eyJleHAiOjE2MDAwMDAwMDB9.",
        domain: "localhost",
        path: "/",
        httpOnly: true,
        sameSite: "Lax",
      },
    ]);

    await page.goto("/");
    await expect(page).toHaveURL(/\/landing/);
    expect((await context.cookies()).some((c) => c.name === "edumerge_token")).toBe(false);
  });
});
