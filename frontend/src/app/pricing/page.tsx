"use client";

import { useCallback, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { BrandMark } from "@/components/BrandMark";
import { ThemeToggle } from "@/components/theme-toggle";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useAuth } from "@/lib/auth-context";
import {
  getBillingMe,
  getBillingPlans,
  redeemCode,
  type BillingMe,
  type BillingPlan,
} from "@/lib/billing";
import {
  ArrowLeft,
  Check,
  Copy,
  Gift,
  Loader2,
  MessageCircle,
  Sparkles,
  Ticket,
  X,
} from "lucide-react";
import { toast } from "sonner";

/**
 * 能力展示文案。
 *
 * <p>「有没有这项能力」由后端 `plans.entitlements_json` 决定（见 {@link capabilityOf}），
 * 这里只负责把能力翻译成人话。这样后端调整套餐能力时前端不会说谎——
 * 最多是文案过时，不会出现「说锁了其实开着」或反之。
 */
const FEATURES: Record<string, { included: string[]; excluded: string[] }> = {
  FREE: {
    included: [
      "8 本讲义同时管理",
      "每日 30 额度：刷题 / 闪卡 / 笔记 / 导图",
      "导师答疑（按额度消耗）",
      "错题本、间隔复习不限次",
    ],
    excluded: [],
  },
  PRO: {
    included: [
      "50 本讲义同时管理",
      "每日 200 额度：全部生成能力",
      "组卷 / 作文批改 / 知识图谱",
      "错题本、间隔复习不限次",
    ],
    excluded: [],
  },
};

/** 重能力文案：锁不锁由 entitlementsJson 决定 */
const HEAVY_FEATURES: Array<{ key: string; label: string }> = [
  { key: "lecture", label: "讲解文稿（逐场景流式生成）" },
  { key: "slides", label: "演示文稿（多页幻灯片）" },
];

/** 解析后端能力开关；解析失败按「无此能力」处理，宁可少承诺 */
function capabilityOf(plan: BillingPlan, key: string): boolean {
  try {
    const parsed = JSON.parse(plan.entitlementsJson ?? "{}") as Record<string, unknown>;
    return parsed[key] === true;
  } catch {
    return false;
  }
}

/** 把套餐映射成展示用的一个价格选项 */
function priceOf(plan: BillingPlan): string {
  return (plan.priceCent / 100).toFixed(0);
}

/** 折算月价，让"日均/月均"可比较 */
function monthlyLabel(plan: BillingPlan): string | null {
  if (plan.priceCent === 0 || plan.durationDays <= 0) return null;
  const months = Math.max(1, Math.round(plan.durationDays / 30));
  if (months <= 1) return null;
  return `≈ ¥${Math.round(plan.priceCent / 100 / months)}/月`;
}

/** 管理员 QQ：内测期激活码人工发放 */
const ADMIN_QQ = "2943331378";

export default function PricingPage() {
  const { user, loading: authLoading } = useAuth();
  const router = useRouter();
  const [plans, setPlans] = useState<BillingPlan[]>([]);
  const [me, setMe] = useState<BillingMe | null>(null);
  const [loadingPlans, setLoadingPlans] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [qqCopied, setQqCopied] = useState(false);

  const [code, setCode] = useState("");
  const [redeeming, setRedeeming] = useState(false);

  const loadPlans = useCallback(async () => {
    setLoadError(null);
    try {
      const data = await getBillingPlans();
      setPlans(data);
    } catch (e) {
      setLoadError(e instanceof Error ? e.message : "套餐加载失败");
    } finally {
      setLoadingPlans(false);
    }
  }, []);

  const loadMe = useCallback(async () => {
    if (!user) return;
    try {
      setMe(await getBillingMe());
    } catch {
      // 权益展示失败不阻断页面主功能
    }
  }, [user]);

  useEffect(() => {
    void loadPlans();
  }, [loadPlans]);

  useEffect(() => {
    void loadMe();
  }, [loadMe]);

  const handleRedeem = async () => {
    const trimmed = code.trim();
    if (!trimmed) {
      toast.error("请输入兑换码");
      return;
    }
    setRedeeming(true);
    try {
      const result = await redeemCode(trimmed);
      toast.success(result.message);
      setCode("");
      await loadMe();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "兑换失败，请稍后重试");
    } finally {
      setRedeeming(false);
    }
  };

  /** 管理员 QQ：内测期激活码人工发放，点号码即复制，避免手机端手抄 */
  const handleCopyQQ = async () => {
    try {
      await navigator.clipboard.writeText(ADMIN_QQ);
      setQqCopied(true);
      toast.success("QQ 号已复制");
      window.setTimeout(() => setQqCopied(false), 1600);
    } catch {
      toast.info(`管理员 QQ：${ADMIN_QQ}`);
    }
  };

  const freePlan = plans.find((p) => p.code === "FREE");
  const proPlans = plans.filter((p) => p.code !== "FREE");

  /** 季卡作为推荐档：备考周期通常 3~6 个月 */
  const recommendedCode = "PRO_QUARTER";

  return (
    <div className="min-h-screen bg-background">
      {/* 顶栏 */}
      <header className="sticky top-0 z-20 border-b border-border/40 bg-background/80 backdrop-blur">
        <div className="mx-auto flex h-14 max-w-6xl items-center justify-between px-4">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => {
                // 从侧栏进来的用户应回到原页面。固定跳 /hub 会让「学习页 → 套餐 → 返回」
                // 落到另一个地方，用户会以为自己走丢了。
                if (typeof window !== "undefined" && window.history.length > 1) router.back();
                else router.push(user ? "/" : "/landing");
              }}
              className="flex items-center gap-1.5 text-[13px] text-muted-foreground transition-colors hover:text-foreground"
            >
              <ArrowLeft className="h-3.5 w-3.5" />
              返回
            </button>
            <span className="text-border">|</span>
            <BrandMark variant="navbar" logoSize={20} />
          </div>
          <div className="flex items-center gap-2">
            <ThemeToggle />
            {!user && !authLoading && (
              <Button size="sm" onClick={() => (window.location.href = "/login")}>
                登录
              </Button>
            )}
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-6xl px-4 py-12">
        {/* Hero */}
        <div className="mx-auto max-w-2xl text-center">
          <h1 className="text-2xl font-semibold tracking-tight sm:text-3xl">
            为你的讲义，配一位 AI 备考教练
          </h1>
          <p className="mt-3 text-[13px] leading-relaxed text-muted-foreground">
            上传教材 → 章节刷题 → 间隔背诵 → 导师答疑。
            <br className="hidden sm:block" />
            额度按 AI 实际消耗折算，用多少算多少，不浪费。
          </p>
        </div>

        {/* 当前权益与用量：让用户在决定是否升级前先看清"我现在还有多少" */}
        {me && !me.unlimited && (
          <div className="mx-auto mt-6 max-w-md rounded-xl border border-border bg-card p-4 shadow-sm">
            <div className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-1.5 text-[12px] font-medium">
                <Check className="h-3.5 w-3.5 text-emerald-600 dark:text-emerald-500" />
                当前档位：{me.planCode === "FREE" ? "体验版" : "进阶 Pro"}
              </span>
              {me.expireAt && (
                <span className="text-[11px] text-muted-foreground">
                  有效期至 {me.expireAt.slice(0, 10)}
                </span>
              )}
            </div>

            {me.quota && me.quota.limit > 0 && (
              <div className="mt-3">
                <div className="flex items-baseline justify-between text-[11px] text-muted-foreground">
                  <span>今日额度</span>
                  <span className="tabular-nums">
                    {me.quota.used} / {me.quota.limit}
                    <span className="ml-1 text-foreground/70">（剩余 {me.quota.remaining}）</span>
                  </span>
                </div>
                <div className="mt-1.5 h-1.5 overflow-hidden rounded-full bg-muted">
                  <div
                    className="h-full rounded-full bg-primary transition-all"
                    style={{
                      width: `${Math.min(100, Math.round((me.quota.used / me.quota.limit) * 100))}%`,
                    }}
                  />
                </div>
                {me.quota.softCapApplied && (
                  <p className="mt-1.5 text-[11px] text-amber-600 dark:text-amber-500">
                    昨日 AI 用量较高，今日额度已按公平使用规则减半。
                  </p>
                )}
              </div>
            )}

            {me.docUsage && !me.docUsage.unlimited && (
              <p className="mt-2 text-[11px] text-muted-foreground">
                讲义容量：{me.docUsage.used} / {me.docUsage.limit} 本（已归档不计入）
              </p>
            )}
          </div>
        )}

        {/* 套餐卡片 */}
        {loadingPlans ? (
          <div className="mt-10 flex justify-center">
            <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
          </div>
        ) : loadError ? (
          <div className="mx-auto mt-10 max-w-md rounded-lg border border-border bg-card p-5 text-center">
            <p className="text-[13px] font-medium">套餐加载失败</p>
            <p className="mt-1 text-[12px] text-muted-foreground">{loadError}</p>
            <Button
              size="sm"
              variant="outline"
              className="mt-3"
              onClick={() => {
                setLoadingPlans(true);
                void loadPlans();
              }}
            >
              重试
            </Button>
          </div>
        ) : (
          <div className="mt-10 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {/* Free */}
            {freePlan && (
              <PriceCard
                key={freePlan.code}
                title={freePlan.name}
                price="¥0"
                sub="永久免费"
                features={FEATURES.FREE.included}
                excluded={HEAVY_FEATURES.filter((f) => !capabilityOf(freePlan, f.key)).map((f) => f.label)}
                quota={`每日 ${freePlan.dailyCredits} 额度 · ${freePlan.maxDocs} 本讲义`}
              />
            )}

            {/* Pro 各周期 */}
            {proPlans.map((plan) => {
              const isRecommended = plan.code === recommendedCode;
              const unlocked = HEAVY_FEATURES.filter((f) => capabilityOf(plan, f.key)).map((f) => f.label);
              const locked = HEAVY_FEATURES.filter((f) => !capabilityOf(plan, f.key)).map((f) => f.label);
              return (
                <PriceCard
                  key={plan.code}
                  title={plan.name}
                  price={`¥${priceOf(plan)}`}
                  sub={
                    plan.durationDays >= 365
                      ? `≈ ¥${(plan.priceCent / 100 / 365).toFixed(1)}/天`
                      : `${plan.durationDays} 天${monthlyLabel(plan) ? ` · ${monthlyLabel(plan)}` : ""}`
                  }
                  features={[...FEATURES.PRO.included, ...unlocked]}
                  excluded={locked}
                  quota={`每日 ${plan.dailyCredits} 额度 · ${plan.maxDocs} 本讲义`}
                  recommended={isRecommended}
                  cta={
                    <Button
                      className="w-full"
                      variant={isRecommended ? "default" : "outline"}
                      onClick={() =>
                        document.getElementById("redeem")?.scrollIntoView({ behavior: "smooth" })
                      }
                    >
                      {isRecommended ? "获取激活码" : "了解激活码"}
                    </Button>
                  }
                />
              );
            })}
          </div>
        )}

        {/* 兑换码 */}
        <div
          id="redeem"
          className="mx-auto mt-10 max-w-xl scroll-mt-20 rounded-xl border border-border bg-card p-5 shadow-sm"
        >
          <div className="flex items-center gap-2">
            <Ticket className="h-4 w-4 text-primary" />
            <h2 className="text-[13px] font-semibold">内测激活码</h2>
          </div>
          <p className="mt-1.5 text-[12px] leading-relaxed text-muted-foreground">
            当前为内测阶段，暂未开放在线支付。激活码由管理员发放，输入后权益立即到账并自动顺延已有剩余天数。
          </p>

          {!user && !authLoading ? (
            <div className="mt-4 flex items-center gap-2 rounded-lg border border-border/60 bg-muted/30 px-3 py-2.5">
              <span className="text-[12px] text-muted-foreground">登录后可兑换</span>
              <Button size="sm" className="ml-auto" onClick={() => (window.location.href = "/login")}>
                去登录
              </Button>
            </div>
          ) : (
            <div className="mt-4 flex gap-2">
              <Input
                value={code}
                onChange={(e) => setCode(e.target.value.toUpperCase())}
                onKeyDown={(e) => {
                  if (e.key === "Enter" && !redeeming) void handleRedeem();
                }}
                placeholder="EM-XXXX-XXXX"
                maxLength={24}
                className="font-mono tracking-wider"
                disabled={redeeming}
              />
              <Button onClick={handleRedeem} disabled={redeeming || !code.trim()} className="shrink-0">
                {redeeming ? <Loader2 className="h-4 w-4 animate-spin" /> : "兑换"}
              </Button>
            </div>
          )}

          <div className="mt-4 flex flex-wrap items-center gap-x-2 gap-y-1 border-t border-border/50 pt-3">
            <MessageCircle className="h-3.5 w-3.5 shrink-0 text-primary" />
            <span className="text-[12px] text-muted-foreground">激活码购买请联系管理员 QQ</span>
            <button
              type="button"
              onClick={() => void handleCopyQQ()}
              aria-label={`复制管理员 QQ ${ADMIN_QQ}`}
              title="点击复制 QQ 号"
              className="inline-flex items-center gap-1.5 rounded-md px-1.5 font-mono text-[13px] font-semibold text-foreground transition-colors hover:bg-primary/10 hover:text-primary max-md:min-h-[44px]"
            >
              {ADMIN_QQ}
              {qqCopied ? (
                <Check className="h-3 w-3 text-emerald-600 dark:text-emerald-400" />
              ) : (
                <Copy className="h-3 w-3 opacity-50" />
              )}
            </button>
          </div>

          <p className="mt-3 flex items-start gap-1.5 text-[11px] leading-relaxed text-muted-foreground">
            <Gift className="mt-0.5 h-3 w-3 shrink-0" />
            内测期激活码人工发放；已生成的内容在权益到期后仍可继续复习，不会被删除。
          </p>
        </div>

        {/* 信任条 */}
        <div className="mt-8 flex flex-wrap items-center justify-center gap-x-6 gap-y-2 text-[11px] text-muted-foreground">
          <span className="flex items-center gap-1.5">
            <Check className="h-3 w-3" /> 基于你上传的材料，答案可回溯原文
          </span>
          <span className="flex items-center gap-1.5">
            <Check className="h-3 w-3" /> 额度按 AI 实际消耗折算
          </span>
          <span className="flex items-center gap-1.5">
            <Check className="h-3 w-3" /> 到期不删已生成内容
          </span>
        </div>

        <p className="mx-auto mt-8 max-w-2xl text-center text-[11px] leading-relaxed text-muted-foreground/70">
          AI 生成内容仅供学习辅助，请对照教材核实。我们不做「包过」「保录用」类承诺。
        </p>
      </main>
    </div>
  );
}

interface PriceCardProps {
  title: string;
  price: string;
  sub: string;
  features: string[];
  excluded: string[];
  quota: string;
  recommended?: boolean;
  cta?: React.ReactNode;
}

function PriceCard({
  title,
  price,
  sub,
  features,
  excluded,
  quota,
  recommended,
  cta,
}: PriceCardProps) {
  return (
    <div
      className={`relative flex flex-col rounded-xl border bg-card p-5 shadow-sm transition-colors ${
        recommended ? "border-primary/50 ring-1 ring-primary/20" : "border-border"
      }`}
    >
      {recommended && (
        <span className="absolute -top-2.5 left-4 rounded-full bg-primary px-2 py-0.5 text-[11px] font-medium text-primary-foreground">
          最受备考生欢迎
        </span>
      )}
      <h3 className="text-[13px] font-semibold">{title}</h3>
      <div className="mt-2 flex items-baseline gap-1.5">
        <span className="text-2xl font-semibold tracking-tight">{price}</span>
        <span className="text-[11px] text-muted-foreground">{sub}</span>
      </div>
      <p className="mt-2 rounded-md bg-muted/40 px-2 py-1.5 text-[11px] text-muted-foreground">
        {quota}
      </p>
      <ul className="mt-3 flex-1 space-y-1.5">
        {features.map((f) => (
          <li key={f} className="flex gap-1.5 text-[12px] leading-relaxed">
            <Check className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-500" />
            <span>{f}</span>
          </li>
        ))}
        {excluded.map((f) => (
          <li key={f} className="flex gap-1.5 text-[12px] leading-relaxed text-muted-foreground/60">
            <X className="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <span>{f}</span>
          </li>
        ))}
      </ul>
      <div className="mt-4">{cta ?? <FreeCta />}</div>
    </div>
  );
}

function FreeCta() {
  return (
    <Button variant="outline" className="w-full" onClick={() => (window.location.href = "/register")}>
      <Sparkles className="mr-1.5 h-4 w-4" />
      免费开始
    </Button>
  );
}
