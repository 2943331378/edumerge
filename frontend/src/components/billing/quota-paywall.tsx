"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { Overlay } from "@/components/ui/overlay";
import { Button } from "@/components/ui/button";
import { AlertCircle, ArrowRight, Lock, ShieldAlert } from "lucide-react";
import { QUOTA_EXCEEDED_EVENT } from "@/lib/api";

interface QuotaDetail {
  reason?: string;
  kind?: string;
  used?: number;
  limit?: number;
  remaining?: number;
  resetAt?: string | null;
  upgradeUrl?: string;
  docCount?: number;
  maxDocs?: number;
}

/**
 * 全局配额付费墙。
 *
 * <p>挂在 {@code request()} 抛 40201 时派发的事件上——这样<b>任何</b>生成入口
 * （笔记/闪卡/测验/讲解/组卷/对话…）撞到额度墙都会自动弹同一个引导，
 * 不需要在每个 catch 里各写一遍 toast，也不会出现"有的入口只提示失败、不给出口"。
 *
 * <p>三种语义分开表达：
 * <ul>
 *   <li>{@code QUOTA_EXHAUSTED} —— 今日额度用完，给"明天再来"出口（不能逼用户升级）</li>
 *   <li>{@code FEATURE_LOCKED} —— 能力墙，主 CTA 是升级</li>
 *   <li>{@code COST_CAP} —— 公平使用上限，说明是异常用量保护，别让用户误以为被限流</li>
 * </ul>
 */
export function QuotaPaywall() {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [detail, setDetail] = useState<QuotaDetail>({});

  useEffect(() => {
    // 节流：连续触发多个请求（如并行生成）时不叠加弹层
    let lastAt = 0;
    const handler = (event: Event) => {
      const now = Date.now();
      if (now - lastAt < 2500) return;
      lastAt = now;
      const incoming = (event as CustomEvent).detail;
      setDetail(incoming && typeof incoming === "object" ? (incoming as QuotaDetail) : {});
      setOpen(true);
    };
    window.addEventListener(QUOTA_EXCEEDED_EVENT, handler);
    return () => window.removeEventListener(QUOTA_EXCEEDED_EVENT, handler);
  }, []);

  const reason = detail.reason ?? "QUOTA_EXHAUSTED";
  const isFeature = reason === "FEATURE_LOCKED";
  const isCostCap = reason === "COST_CAP";
  const isDocLimit = reason === "DOC_LIMIT";

  const title = isFeature
    ? "该能力需升级 Pro"
    : isCostCap
      ? "今日用量已达公平上限"
      : isDocLimit
        ? "讲义数量已达上限"
        : "今日额度已用完";
  const description = isFeature
    ? "讲解文稿与演示文稿是 Pro 能力。免费版仍可正常刷题、做闪卡、记笔记和向导师提问。"
    : isCostCap
      ? "检测到今日 AI 用量异常偏高，已自动暂停生成以保护账号。明日自动恢复。"
      : isDocLimit
        ? `当前 ${detail.docCount ?? detail.used ?? 0}/${detail.maxDocs ?? detail.limit ?? 0} 本。归档或删除旧讲义可立即腾出名额（已归档不计入上限），已生成的内容不会丢失。`
        : "已生成的题目、卡片和笔记仍可继续刷，复习不限次。额度每天 00:00 重置。";

  const Icon = isFeature ? Lock : isCostCap ? ShieldAlert : AlertCircle;

  const goUpgrade = () => {
    setOpen(false);
    router.push(detail.upgradeUrl ?? "/pricing");
  };

  const goManageDocs = () => {
    setOpen(false);
    router.push("/hub");
  };

  return (
    <Overlay
      open={open}
      onClose={() => setOpen(false)}
      label={title}
      contentClassName="w-full max-w-sm rounded-2xl border border-border/60 bg-card p-5 shadow-lg"
    >
      <div className="flex items-start gap-3">
        <div className="mt-0.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-amber-500/12">
          <Icon className="h-4 w-4 text-amber-600 dark:text-amber-500" />
        </div>
        <div className="min-w-0">
          <h2 className="text-[14px] font-semibold">{title}</h2>
          <p className="mt-1 text-[12px] leading-relaxed text-muted-foreground">{description}</p>
          {!isFeature && !isDocLimit && typeof detail.limit === "number" && detail.limit > 0 && (
            <p className="mt-2 text-[11px] tabular-nums text-muted-foreground/80">
              今日已用 {detail.used ?? 0} / {detail.limit} 额度
              {detail.resetAt ? ` · ${detail.resetAt.slice(5, 16).replace("T", " ")} 重置` : ""}
            </p>
          )}
        </div>
      </div>

      <div className="mt-4 flex gap-2">
        <Button
          variant="outline"
          className="flex-1"
          onClick={isDocLimit ? goManageDocs : () => setOpen(false)}
        >
          {isFeature ? "先用其他功能" : isDocLimit ? "管理讲义" : "明天再来"}
        </Button>
        <Button className="flex-1" onClick={goUpgrade}>
          {isFeature ? "查看 Pro 权益" : isDocLimit ? "升级扩容" : "了解 Pro"}
          <ArrowRight className="ml-1 h-3.5 w-3.5" />
        </Button>
      </div>
    </Overlay>
  );
}
