"use client";

import { useCallback, useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import {
  adminCreateRedeemCodes,
  adminListRedeemCodes,
  adminRedeemStats,
  adminUpdateCodeStatus,
  type RedeemCodeRow,
} from "@/lib/billing";
import { Check, Copy, Loader2, Ticket, TicketX, TicketCheck } from "lucide-react";
import { toast } from "sonner";

/**
 * 管理端：计费与激活码。
 *
 * <p>当前阶段的商业验证靠「兑换码」，所以这个页面的核心动作只有两个：
 * 批量生成码、看兑换情况。没有订单、没有支付回调。
 */
export default function AdminBillingPage() {
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  const [codes, setCodes] = useState<RedeemCodeRow[]>([]);
  const [stats, setStats] = useState<{
    totalCodes: number;
    disabledCodes: number;
    redeemRecords: number;
  } | null>(null);
  const [loading, setLoading] = useState(true);
  const [generating, setGenerating] = useState(false);
  const [generatedCodes, setGeneratedCodes] = useState<string[]>([]);

  const [form, setForm] = useState({
    planCode: "PRO_QUARTER",
    durationDays: 60,
    count: 10,
    maxUses: 1,
    expireAt: "",
    note: "",
  });

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [list, s] = await Promise.all([adminListRedeemCodes({ limit: 300 }), adminRedeemStats()]);
      setCodes(list);
      setStats(s);
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "加载失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const handleGenerate = async () => {
    if (form.count < 1 || form.count > 500) {
      toast.error("生成数量需在 1~500 之间");
      return;
    }
    setGenerating(true);
    try {
      const result = await adminCreateRedeemCodes({
        planCode: form.planCode,
        durationDays: form.durationDays,
        count: form.count,
        maxUses: form.maxUses,
        expireAt: form.expireAt.trim() || undefined,
        note: form.note.trim() || undefined,
      });
      setGeneratedCodes(result.codes);
      toast.success(`已生成 ${result.count} 个兑换码`);
      await load();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "生成失败");
    } finally {
      setGenerating(false);
    }
  };

  const copyAll = async () => {
    try {
      await navigator.clipboard.writeText(generatedCodes.join("\n"));
      toast.success(`已复制 ${generatedCodes.length} 个兑换码`);
    } catch {
      toast.error("复制失败，请手动选择");
    }
  };

  const toggleStatus = async (row: RedeemCodeRow) => {
    const next = row.status === "ACTIVE" ? "DISABLED" : "ACTIVE";
    if (next === "DISABLED") {
      const ok = await confirm({
        title: "停用这个兑换码？",
        description: `${row.code} 停用后无法再被兑换，已兑换的权益不受影响。可随时重新启用。`,
      });
      if (!ok) return;
    }
    try {
      await adminUpdateCodeStatus(row.id, next);
      toast.success(next === "ACTIVE" ? "已启用" : "已停用");
      await load();
    } catch (e) {
      toast.error(e instanceof Error ? e.message : "操作失败");
    }
  };

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-lg font-semibold">计费与激活码</h1>
        <p className="mt-1 text-[12px] text-muted-foreground">
          内测阶段用激活码验证付费意愿，暂未接入在线支付。生成后把码发给用户体验 Pro。
        </p>
      </div>

      {/* 统计 */}
      {stats && (
        <div className="grid grid-cols-3 gap-3">
          <StatCard label="已生成码" value={stats.totalCodes} icon={<Ticket className="h-4 w-4" />} />
          <StatCard
            label="已兑换"
            value={stats.redeemRecords}
            icon={<TicketCheck className="h-4 w-4" />}
          />
          <StatCard
            label="已停用"
            value={stats.disabledCodes}
            icon={<TicketX className="h-4 w-4" />}
          />
        </div>
      )}

      {/* 生成表单 */}
      <div className="rounded-[10px] border border-border bg-card p-5 shadow-sm">
        <h2 className="text-[13px] font-semibold">批量生成</h2>
        <div className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          <Field label="套餐">
            <select
              value={form.planCode}
              onChange={(e) => setForm({ ...form, planCode: e.target.value })}
              className="w-full rounded-md border border-border/50 bg-muted/30 px-2 py-2 text-[13px] outline-none focus:border-primary/50"
            >
              <option value="PRO_QUARTER">Pro（季卡档位）</option>
              <option value="PRO_MONTH">Pro（月卡档位）</option>
              <option value="PRO_YEAR">Pro（年卡档位）</option>
            </select>
          </Field>
          <Field label="赠送天数" hint="与档位解耦，60 天即 60 天">
            <Input
              type="number"
              min={1}
              max={3650}
              value={form.durationDays}
              onChange={(e) => setForm({ ...form, durationDays: Number(e.target.value) })}
            />
          </Field>
          <Field label="生成数量" hint="单批最多 500">
            <Input
              type="number"
              min={1}
              max={500}
              value={form.count}
              onChange={(e) => setForm({ ...form, count: Number(e.target.value) })}
            />
          </Field>
          <Field label="每码可用次数" hint="默认 1（一码一人）">
            <Input
              type="number"
              min={1}
              max={1000}
              value={form.maxUses}
              onChange={(e) => setForm({ ...form, maxUses: Number(e.target.value) })}
            />
          </Field>
          <Field label="码失效时间" hint="留空 = 永久有效">
            <Input
              value={form.expireAt}
              onChange={(e) => setForm({ ...form, expireAt: e.target.value })}
              placeholder="2026-12-31T23:59:59"
            />
          </Field>
          <Field label="备注">
            <Input
              value={form.note}
              onChange={(e) => setForm({ ...form, note: e.target.value })}
              placeholder="如：内测体验群 / 渠道 A"
              maxLength={200}
            />
          </Field>
        </div>
        <div className="mt-4 flex items-center gap-2">
          <Button onClick={handleGenerate} disabled={generating}>
            {generating ? <Loader2 className="mr-1.5 h-4 w-4 animate-spin" /> : null}
            生成兑换码
          </Button>
          <span className="text-[11px] text-muted-foreground">
            单码 ¥0 · 仅用于内测发放，不产生收入
          </span>
        </div>

        {generatedCodes.length > 0 && (
          <div className="mt-4 rounded-lg border border-emerald-500/25 bg-emerald-500/5 p-3">
            <div className="flex items-center justify-between">
              <p className="flex items-center gap-1.5 text-[12px] font-medium text-emerald-700 dark:text-emerald-400">
                <Check className="h-3.5 w-3.5" />
                本批生成 {generatedCodes.length} 个
              </p>
              <Button size="sm" variant="outline" onClick={copyAll}>
                <Copy className="mr-1.5 h-3.5 w-3.5" />
                复制全部
              </Button>
            </div>
            <pre className="mt-2 max-h-40 overflow-auto whitespace-pre-wrap break-all rounded-md bg-background/60 p-2 font-mono text-[11px] leading-relaxed">
              {generatedCodes.join("\n")}
            </pre>
          </div>
        )}
      </div>

      {/* 列表 */}
      <div className="rounded-[10px] border border-border bg-card shadow-sm">
        <div className="flex items-center justify-between border-b border-border/50 px-5 py-4">
          <h2 className="text-[13px] font-semibold">兑换码列表</h2>
          <span className="text-[11px] text-muted-foreground">最近 300 条</span>
        </div>
        {loading ? (
          <div className="flex justify-center py-10">
            <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
          </div>
        ) : codes.length === 0 ? (
          <div className="py-10 text-center text-[12px] text-muted-foreground">
            还没有兑换码，先在上方批量生成
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-[13px] tabular-nums">
              <thead>
                <tr className="bg-muted/50 text-left text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                  <th className="px-4 py-2.5">兑换码</th>
                  <th className="px-4 py-2.5">套餐</th>
                  <th className="px-4 py-2.5">天数</th>
                  <th className="px-4 py-2.5">已用</th>
                  <th className="px-4 py-2.5">失效时间</th>
                  <th className="px-4 py-2.5">状态</th>
                  <th className="px-4 py-2.5">备注</th>
                  <th className="px-4 py-2.5">操作</th>
                </tr>
              </thead>
              <tbody>
                {codes.map((row) => (
                  <tr key={row.id} className="border-b border-border/50 hover:bg-muted/30">
                    <td className="px-4 py-2.5 font-mono text-[12px]">{row.code}</td>
                    <td className="px-4 py-2.5 text-[12px] text-muted-foreground">{row.planCode}</td>
                    <td className="px-4 py-2.5">{row.durationDays}</td>
                    <td className="px-4 py-2.5">
                      {row.usedCount} / {row.maxUses}
                    </td>
                    <td className="px-4 py-2.5 text-[12px] text-muted-foreground">
                      {row.expireAt ? row.expireAt.slice(0, 10) : "永久"}
                    </td>
                    <td className="px-4 py-2.5">
                      <span
                        className={`rounded-full px-2 py-0.5 text-[11px] ${
                          row.status === "ACTIVE"
                            ? "bg-emerald-500/12 text-emerald-700 dark:text-emerald-400"
                            : "bg-muted text-muted-foreground"
                        }`}
                      >
                        {row.status === "ACTIVE" ? "可用" : "停用"}
                      </span>
                    </td>
                    <td className="max-w-[180px] truncate px-4 py-2.5 text-[12px] text-muted-foreground">
                      {row.note ?? "—"}
                    </td>
                    <td className="px-4 py-2.5">
                      <button
                        type="button"
                        onClick={() => toggleStatus(row)}
                        className="rounded-md border border-border/60 px-2.5 py-1.5 text-[12px] text-foreground/70 transition-colors hover:bg-muted max-md:min-h-[44px] max-md:min-w-[44px]"
                      >
                        {row.status === "ACTIVE" ? "停用" : "启用"}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {confirmDialog}
    </div>
  );
}

function StatCard({ label, value, icon }: { label: string; value: number; icon: React.ReactNode }) {
  return (
    <div className="rounded-[10px] border border-border bg-card px-4 py-3 shadow-sm">
      <div className="flex items-center gap-1.5 text-[11px] text-muted-foreground">
        {icon}
        {label}
      </div>
      <p className="mt-1 text-xl font-semibold tabular-nums">{value}</p>
    </div>
  );
}

function Field({
  label,
  hint,
  children,
}: {
  label: string;
  hint?: string;
  children: React.ReactNode;
}) {
  return (
    <label className="block">
      <span className="mb-1 flex items-baseline gap-1.5 text-[11px] text-muted-foreground">
        {label}
        {hint && <span className="text-muted-foreground/60">{hint}</span>}
      </span>
      {children}
    </label>
  );
}
