import { Skeleton } from "@/components/ui/skeleton";

export default function Loading() {
  // 路由级骨架 — 高度对齐目标布局，避免内容到达时大幅跳动
  return (
    <div className="flex h-full" aria-busy="true" aria-label="页面加载中">
      {/* 侧栏骨架（桌面端；移动端由底部导航承接，不占位） */}
      <div className="hidden md:flex w-[260px] shrink-0 flex-col gap-3 border-r border-border/50 bg-card/60 p-4">
        <Skeleton className="h-12 w-12 rounded-2xl" />
        <div className="space-y-2 pt-2">
          {[1, 2, 3, 4].map((i) => (
            <Skeleton key={i} className="h-8 rounded-lg" />
          ))}
        </div>
      </div>
      <div className="flex-1 min-w-0 flex flex-col">
        <div className="flex h-12 shrink-0 items-center gap-3 border-b border-border/50 px-4">
          <Skeleton className="h-6 w-28 rounded-md" />
          <Skeleton className="h-6 w-20 rounded-md bg-muted/70 ml-auto" />
        </div>
        <div className="flex-1 flex flex-col items-center gap-4 px-6 pt-10">
          <Skeleton className="h-8 w-2/5 rounded-lg" />
          <div className="flex w-full max-w-2xl flex-col gap-2.5">
            <Skeleton className="h-4 w-full rounded" />
            <Skeleton className="h-4 w-11/12 rounded" />
            <Skeleton className="h-4 w-4/5 rounded" />
            <Skeleton className="h-28 w-full rounded-xl bg-muted/70" />
            <Skeleton className="h-4 w-3/5 rounded" />
          </div>
        </div>
      </div>
    </div>
  );
}
