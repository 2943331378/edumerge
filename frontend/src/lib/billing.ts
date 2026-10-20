import { request } from "./api";

/**
 * 计费相关接口（Phase B：套餐展示 + 兑换码）。
 *
 * <p>支付通道尚未接入：当前阶段的目的是用兑换码验证付费意愿，
 * 因此这里没有下单/支付函数。
 */

export interface BillingPlan {
  code: string;
  name: string;
  /** 价格（分）；0 表示免费档 */
  priceCent: number;
  /** 有效天数；0 表示免费档 */
  durationDays: number;
  /** 每日额度（credits，成本权重） */
  dailyCredits: number;
  maxDocs: number;
  /** 能力开关 JSON 字符串，如 {"lecture":true,"slides":true} */
  entitlementsJson?: string | null;
}

export interface BillingMe {
  planCode: string;
  expireAt?: string | null;
  dailyCredits: number;
  maxDocs: number;
  features: string[];
  /** ADMIN 恒为 true */
  unlimited: boolean;
  /** 今日额度（与 /quota/me 同源，避免一张卡片发多个请求） */
  quota?: {
    used: number;
    /** ADMIN 为 -1 */
    limit: number;
    remaining: number;
    resetAt?: string | null;
    /** 昨日成本超过软顶时今日额度已打折 */
    softCapApplied?: boolean;
  };
  /** 讲义容量（活跃文档，不含已归档） */
  docUsage?: { used: number; limit: number; unlimited: boolean };
}

export interface RedeemResult {
  planCode: string;
  grantedDays: number;
  expireAt: string;
  message: string;
}

export interface RedeemCodeRow {
  id: number;
  code: string;
  planCode: string;
  durationDays: number;
  maxUses: number;
  usedCount: number;
  expireAt?: string | null;
  status: "ACTIVE" | "DISABLED";
  batchNo?: string | null;
  note?: string | null;
  createdAt?: string | null;
}

export interface CreateCodesPayload {
  planCode: string;
  durationDays: number;
  count: number;
  maxUses?: number;
  /** ISO local datetime，如 2026-12-31T23:59:59；空 = 永久 */
  expireAt?: string;
  note?: string;
}

/** 套餐列表（公开） */
export async function getBillingPlans(): Promise<BillingPlan[]> {
  return request<BillingPlan[]>("/billing/plans");
}

/** 我的权益 */
export async function getBillingMe(): Promise<BillingMe> {
  return request<BillingMe>("/billing/me");
}

/** 兑换码兑换 */
export async function redeemCode(code: string): Promise<RedeemResult> {
  return request<RedeemResult>("/billing/redeem", {
    method: "POST",
    body: JSON.stringify({ code }),
  });
}

// ===== 管理端 =====

export async function adminListRedeemCodes(params?: {
  status?: string;
  batchNo?: string;
  limit?: number;
}): Promise<RedeemCodeRow[]> {
  const qs = new URLSearchParams();
  if (params?.status) qs.set("status", params.status);
  if (params?.batchNo) qs.set("batchNo", params.batchNo);
  if (params?.limit) qs.set("limit", String(params.limit));
  const query = qs.toString();
  return request<RedeemCodeRow[]>(`/admin/billing/codes${query ? `?${query}` : ""}`);
}

export async function adminCreateRedeemCodes(
  payload: CreateCodesPayload,
): Promise<{ count: number; codes: string[]; planCode: string; durationDays: number }> {
  return request("/admin/billing/codes", {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export async function adminUpdateCodeStatus(
  id: number,
  status: "ACTIVE" | "DISABLED",
): Promise<void> {
  return request<void>(`/admin/billing/codes/${id}`, {
    method: "PATCH",
    body: JSON.stringify({ status }),
  });
}

export interface RedeemStats {
  totalCodes: number;
  disabledCodes: number;
  redeemRecords: number;
  /** 兑换记录 / 码总数（含多次可用码，仅作漏斗参考） */
  redeemRate: number;
  /** 有效 Pro 用户数（含赠送/兑换，不是"已付款"） */
  activeProUsers: number;
  expiringWithin7d: number;
  expiringWithin30d: number;
  /** 按套餐标价折算的经常性收入（元），含赠送用户，非当月实收 */
  listPriceMrrYuan: number;
}

export interface CalibrationRow {
  action: string;
  calls: number;
  costYuan: number;
  costPerCallYuan: number;
  chargedCredits: number;
  chargedYuan: number;
  /** 收取倍数：>1 收得比实际贵，<1 在补贴用户 */
  chargedRatio: number | null;
  configuredWeight: number | null;
  suggestedWeight: number;
}

export async function adminRedeemStats(): Promise<RedeemStats> {
  return request("/admin/billing/stats");
}

/** 权重校准：预扣 credits vs 真实 token 成本 */
export async function adminCalibration(days = 7): Promise<{
  days: number;
  creditUnitYuan: number;
  rows: CalibrationRow[];
  failOpenCount: number;
}> {
  return request(`/admin/usage/calibration?days=${days}`);
}
