export default function Loading() {
  // 路由级骨架 — 高度对齐目标布局，避免内容到达时大幅跳动
  return (
    <div className="flex h-full" aria-busy="true" aria-label="页面加载中">
      {/* 侧栏骨架（桌面端；移动端由底部导航承接，不占位） */}
      <div className="hidden md:flex w-[260px] shrink-0 flex-col gap-3 border-r border-border/50 bg-card/60 p-4">
        <div className="h-12 w-12 rounded-2xl bg-muted animate-pulse" />
        <div className="space-y-2 pt-2">
          {[1, 2, 3, 4].map((i) => (
            <div key={i} className="h-8 rounded-lg bg-muted animate-pulse" />
          ))}
        </div>
      </div>
      <div className="flex-1 min-w-0 flex flex-col">
        <div className="flex h-12 shrink-0 items-center gap-3 border-b border-border/50 px-4">
          <div className="h-6 w-28 rounded-md bg-muted animate-pulse" />
          <div className="h-6 w-20 rounded-md bg-muted/70 animate-pulse ml-auto" />
        </div>
        <div className="flex-1 flex flex-col items-center gap-4 px-6 pt-10">
          <div className="h-8 w-2/5 rounded-lg bg-muted animate-pulse" />
          <div className="flex w-full max-w-2xl flex-col gap-2.5">
            <div className="h-4 w-full rounded bg-muted animate-pulse" />
            <div className="h-4 w-11/12 rounded bg-muted animate-pulse" />
            <div className="h-4 w-4/5 rounded bg-muted animate-pulse" />
            <div className="h-28 w-full rounded-xl bg-muted/70 animate-pulse" />
            <div className="h-4 w-3/5 rounded bg-muted animate-pulse" />
          </div>
        </div>
      </div>
    </div>
  );
}
