"use client";

/**
 * 全局导航壳布局器 — 桌面端 [侧栏 | 内容区] 结构。
 * sidebar 由各页面注入（学习页 = AppSidebar 文档树；学科页 = 学科快捷面板；…），
 * 移动端侧栏由各页面自理（主页为抽屉，其余页面保留自有 header）。
 */
export function AppShell({ sidebar, children }: { sidebar?: React.ReactNode; children: React.ReactNode }) {
  return (
    <div className="flex h-full overflow-hidden">
      {sidebar}
      <div className="flex-1 min-w-0 flex flex-col h-full">{children}</div>
    </div>
  );
}
