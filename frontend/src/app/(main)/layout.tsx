"use client";

import { ShellProvider } from "@/components/shell/shell-context";

/**
 * 主视图路由组布局 — 学习/学科/广场/看板四页共享导航壳状态。
 * 侧栏本体由各页面注入 AppShell（学习页的侧栏含业务数据，必须由页面渲染）；
 * admin / tutor / 登录等页面不套壳，留在路由组外。
 */
export default function MainLayout({ children }: { children: React.ReactNode }) {
  return <ShellProvider>{children}</ShellProvider>;
}
