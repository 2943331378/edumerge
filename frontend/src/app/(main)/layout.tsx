"use client";

import { ShellProvider } from "@/components/shell/shell-context";
import { QuotaPaywall } from "@/components/billing/quota-paywall";

/**
 * 主视图路由组布局 — 学习/学科/广场/看板四页共享导航壳状态。
 * 侧栏本体由各页面注入 AppShell（学习页的侧栏含业务数据，必须由页面渲染）；
 * admin / tutor / 登录等页面不套壳，留在路由组外。
 *
 * <p>配额付费墙挂在这一层：主视图里的所有生成入口（笔记/闪卡/测验/讲解/组卷…）
 * 共用一个实例，撞额度时自动弹升级引导，无需各页面单独接管。
 */
export default function MainLayout({ children }: { children: React.ReactNode }) {
  return (
    <ShellProvider>
      {children}
      <QuotaPaywall />
    </ShellProvider>
  );
}
