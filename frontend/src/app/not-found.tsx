import Link from "next/link";
import { Button } from "@/components/ui/button";
import { FileQuestion, Home } from "lucide-react";

export default function NotFound() {
  return (
    <div className="flex h-full flex-col items-center justify-center gap-5 p-8 text-center">
      <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
        <FileQuestion className="h-7 w-7 text-muted-foreground/50" />
      </div>
      <div className="space-y-1.5">
        <p className="font-brand text-4xl font-bold tabular-nums text-primary/35">404</p>
        <h1 className="text-lg font-semibold text-foreground">页面不存在</h1>
        <p className="text-sm text-muted-foreground">链接可能已过期或地址有误。</p>
      </div>
      <Link href="/">
        <Button size="sm" className="rounded-xl gap-1.5">
          <Home className="h-3.5 w-3.5" />
          回到学习页
        </Button>
      </Link>
    </div>
  );
}
