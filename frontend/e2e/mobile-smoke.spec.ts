import { test, expect } from "@playwright/test";
import { installMockApi } from "./mock-api";

/**
 * 移动端冒烟 + 引导卡布局回归（审计 F2-002/F2-023）。
 * 视口在 spec 内控制（与 workspace.spec 同模式）：390×844 触控。
 */
test.use({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });

test.beforeEach(async ({ page }) => {
  await page.route(/https:\/\/fonts\.(?:googleapis|gstatic)\.com\/.*/, (route) => route.abort());
  await page.addInitScript(() => {
    try {
      const now = new Date();
      const day = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
      localStorage.setItem("edumerge_today_action_dismissed", day);
      localStorage.setItem("tutor_docked", "0");
    } catch {
      // ignore
    }
  });
});

test("mobile: 首次上传后引导卡不溢出 390 视口（F2-002 回归 + F2-004 触发点）", async ({ page }) => {
  await installMockApi(page);
  await page.goto("/login");
  await page.waitForLoadState("networkidle");
  await page.locator("#login-username").fill("testuser");
  await page.locator("#login-password").fill("test123");
  await page.getByRole("button", { name: "登录", exact: true }).click();
  await page.waitForLoadState("networkidle");

  // 登录后不自动弹引导（F2-004）
  await page.waitForTimeout(2500);
  await expect(page.getByRole("dialog", { name: /使用引导/ })).toHaveCount(0);

  // 首次上传完成 = 引导触发点
  const input = page.locator('label:has-text("拖拽文件到此处") input[type="file"]');
  await input.setInputFiles({
    name: "线性代数.md",
    mimeType: "text/markdown",
    buffer: Buffer.from("# 线性代数\n\n矩阵乘法不满足交换律。"),
  });

  const tour = page.getByRole("dialog", { name: /使用引导/ });
  await expect(tour).toBeVisible({ timeout: 20000 });

  // 「下一步」按钮完整落在视口内（修复前被裁切出右屏缘）
  const next = page.getByRole("button", { name: /下一步/ });
  await expect(next).toBeVisible();
  const box = await next.boundingBox();
  expect(box).toBeTruthy();
  expect(box!.x).toBeGreaterThanOrEqual(0);
  expect(box!.x + box!.width).toBeLessThanOrEqual(390);

  // 关闭按钮不与步骤图标重叠（修复前压住第 6 个图标）
  const close = page.getByRole("button", { name: "关闭引导" });
  const closeBox = await close.boundingBox();
  const lastIcon = page.getByText("学习日志", { exact: true }).first();
  const iconBox = await lastIcon.boundingBox();
  if (closeBox && iconBox) {
    const overlap =
      closeBox.x < iconBox.x + iconBox.width &&
      closeBox.x + closeBox.width > iconBox.x &&
      closeBox.y < iconBox.y + iconBox.height &&
      closeBox.y + closeBox.height > iconBox.y;
    expect(overlap, "关闭按钮与步骤图标重叠").toBe(false);
  }
});

test("mobile: 登录后工作台显示底部 TabBar 且无引导遮罩", async ({ page }) => {
  await installMockApi(page);
  await page.addInitScript(() => {
    try {
      localStorage.setItem("edumerge_onboarding_done_1", "1");
    } catch {
      // ignore
    }
  });
  await page.goto("/login");
  await page.waitForLoadState("networkidle");
  await page.locator("#login-username").fill("testuser");
  await page.locator("#login-password").fill("test123");
  await page.getByRole("button", { name: "登录", exact: true }).click();

  // 底部 TabBar 四个入口（AppShell 移动形态，aria-label button）
  for (const label of ["学习", "学科", "广场", "看板"]) {
    await expect(page.getByRole("button", { name: label, exact: true }).last()).toBeVisible({ timeout: 15000 });
  }
  await expect(page.getByRole("dialog", { name: /使用引导/ })).toHaveCount(0);
});
