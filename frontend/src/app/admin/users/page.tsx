"use client";

import { useEffect, useState } from "react";
import {
  listAdminUsers, updateUserRole, toggleUserStatus,
  getUserDetail, exportUsersCsv, type AdminUser, type UserDetail,
} from "@/lib/api";
import { StatusBadge } from "@/components/admin/StatusBadge";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { Overlay } from "@/components/ui/overlay";
import { cn } from "@/lib/utils";
import { Search, Download, X, FileText, MessageSquare, Brain, Zap, Loader2 } from "lucide-react";

const activityLabel = (l: string) => l === "active" ? "活跃" : l === "uploaded" ? "仅上传" : "无活动";
const activityVariant = (l: string) => l === "active" ? "green" as const : l === "uploaded" ? "yellow" as const : "slate" as const;

const formatSize = (bytes: number) => {
  if (bytes < 1024) return bytes + " B";
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + " KB";
  return (bytes / (1024 * 1024)).toFixed(1) + " MB";
};

export default function AdminUsersPage() {
  const [users, setUsers] = useState<AdminUser[]>([]);
  const [filtered, setFiltered] = useState<AdminUser[]>([]);
  const [search, setSearch] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [actionMsg, setActionMsg] = useState("");
  const [actionMsgIsError, setActionMsgIsError] = useState(false);
  const [detailUser, setDetailUser] = useState<UserDetail | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  useEffect(() => {
    listAdminUsers()
      .then((d) => { setUsers(d); setFiltered(d); })
      .catch((e) => setError(e instanceof Error ? e.message : "加载失败"))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    const q = search.toLowerCase();
    setFiltered(users.filter((u) =>
      u.username.toLowerCase().includes(q) ||
      (u.displayName ?? "").toLowerCase().includes(q) ||
      u.email.toLowerCase().includes(q)
    ));
  }, [search, users]);

  const handleToggleStatus = async (u: AdminUser) => {
    const disabling = u.status === 1;
    const ok = await confirm({
      title: disabling ? `禁用「${u.username}」？` : `启用「${u.username}」？`,
      description: disabling ? "禁用后该用户将无法登录和使用平台，可随时重新启用。" : "恢复该用户的登录与使用权限。",
      confirmLabel: disabling ? "禁用" : "启用",
      destructive: disabling,
    });
    if (!ok) return;
    try {
      const s = u.status === 1 ? 0 : 1;
      await toggleUserStatus(u.id, s);
      setUsers((p) => p.map((x) => x.id === u.id ? { ...x, status: s } : x));
      setActionMsgIsError(false);
      setActionMsg(s === 1 ? "已启用" : "已禁用");
      setTimeout(() => setActionMsg(""), 2000);
    } catch (e) {
      setActionMsgIsError(true);
      setActionMsg(e instanceof Error ? e.message : "操作失败");
      setTimeout(() => setActionMsg(""), 3000);
    }
  };

  const handleToggleRole = async (u: AdminUser) => {
    const promoting = u.role !== "ADMIN";
    const ok = await confirm({
      title: promoting ? `将「${u.username}」提升为管理员？` : `将「${u.username}」降为普通用户？`,
      description: promoting
        ? "管理员可访问管理端全部功能：用户管理、资料审核、系统配置，请谨慎授权。"
        : "移除该用户的管理员权限，其将无法再访问管理端。",
      confirmLabel: promoting ? "提升" : "降权",
      destructive: !promoting,
    });
    if (!ok) return;
    try {
      const r = u.role === "ADMIN" ? "USER" : "ADMIN";
      await updateUserRole(u.id, r);
      setUsers((p) => p.map((x) => x.id === u.id ? { ...x, role: r } : x));
      setActionMsgIsError(false);
      setActionMsg("角色已更新");
      setTimeout(() => setActionMsg(""), 2000);
    } catch (e) {
      setActionMsgIsError(true);
      setActionMsg(e instanceof Error ? e.message : "操作失败");
      setTimeout(() => setActionMsg(""), 3000);
    }
  };

  const openDetail = async (u: AdminUser) => {
    setDetailLoading(true);
    try {
      const detail = await getUserDetail(u.id);
      setDetailUser(detail);
    } catch (e) {
      setActionMsgIsError(true);
      setActionMsg(e instanceof Error ? e.message : "加载详情失败");
      setTimeout(() => setActionMsg(""), 3000);
    } finally {
      setDetailLoading(false);
    }
  };

  const handleExport = async () => {
    try {
      const blob = await exportUsersCsv();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `edumerge_users_${new Date().toISOString().slice(0, 10)}.csv`;
      a.click();
      URL.revokeObjectURL(url);
      setActionMsgIsError(false);
      setActionMsg("导出成功");
      setTimeout(() => setActionMsg(""), 2000);
    } catch (e) {
      setActionMsgIsError(true);
      setActionMsg(e instanceof Error ? e.message : "导出失败");
      setTimeout(() => setActionMsg(""), 3000);
    }
  };

  if (loading) {
    return (
      <div className="space-y-4">
        <div className="h-10 w-64 animate-pulse rounded-md bg-muted" />
        <div className="h-[400px] animate-pulse rounded-[10px] bg-muted" />
      </div>
    );
  }

  if (error) {
    return (
      <div className="rounded-[10px] border border-destructive/30 bg-destructive/5 p-6 text-center">
        <p className="text-sm text-destructive">{error}</p>
      </div>
    );
  }

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <div className="relative">
          <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
          <input
            type="text" placeholder="搜索用户名、显示名或邮箱..."
            value={search} onChange={(e) => setSearch(e.target.value)}
            className="h-10 w-64 sm:w-80 rounded-md border border-border bg-card pl-10 pr-4 text-[13px] outline-none placeholder:text-muted-foreground/60 focus:border-primary/40 focus:ring-1 focus:ring-primary/20"
          />
        </div>
        <div className="flex items-center gap-3">
          {actionMsg && (
            <span className={cn("text-[13px]", actionMsgIsError ? "text-destructive" : "text-emerald-600")}>
              {actionMsg}
            </span>
          )}
          <button
            onClick={handleExport}
            className="flex items-center gap-1.5 rounded-md border border-border bg-card px-3 py-2 text-[12px] font-medium text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
          >
            <Download className="h-3.5 w-3.5" />
            导出 CSV
          </button>
        </div>
      </div>

      <div className="overflow-hidden rounded-[10px] border border-border bg-card shadow-sm">
        <div className="overflow-x-auto">
          <table className="w-full text-[13px] tabular-nums">
            <thead>
              <tr className="bg-muted/50 text-left text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                <th className="px-4 py-2.5">用户</th>
                <th className="px-4 py-2.5">邮箱</th>
                <th className="px-4 py-2.5">角色</th>
                <th className="px-4 py-2.5">文档</th>
                <th className="px-4 py-2.5">测验/闪卡 (14d)</th>
                <th className="px-4 py-2.5">活跃度</th>
                <th className="px-4 py-2.5">注册日期</th>
                <th className="px-4 py-2.5">操作</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((u) => (
                <tr key={u.id} className="border-b border-border/50 hover:bg-muted/30">
                  <td className="px-4 py-2.5">
                    <button onClick={() => openDetail(u)} className="flex items-center gap-2.5 text-left hover:underline">
                      <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-md text-[11px] font-semibold text-white"
                           style={{ background: u.activityLevel === "active" ? "var(--primary)" : "#6B6560" }}>
                        {(u.displayName ?? u.username).charAt(0)}
                      </div>
                      <div>
                        <span className="font-medium">{u.username}</span>
                        {u.displayName && <span className="ml-1.5 text-[11px] text-muted-foreground">{u.displayName}</span>}
                      </div>
                    </button>
                  </td>
                  <td className="px-4 py-2.5 text-muted-foreground">{u.email}</td>
                  <td className="px-4 py-2.5">
                    <button
                      onClick={() => handleToggleRole(u)}
                      className="cursor-pointer hover:opacity-80 rounded-md transition-opacity"
                      title={u.role === "ADMIN" ? "点击降为普通用户（需确认）" : "点击提升为管理员（需确认）"}
                    >
                      <StatusBadge variant={u.role === "ADMIN" ? "brand" : "slate"}>
                        {u.role === "ADMIN" ? "管理员" : "用户"}
                      </StatusBadge>
                    </button>
                  </td>
                  <td className="px-4 py-2.5 tabular-nums">{u.docCount}</td>
                  <td className="px-4 py-2.5 tabular-nums">
                    {u.recentQuizAttempts}/{u.recentFlashcardReviews}
                  </td>
                  <td className="px-4 py-2.5">
                    <StatusBadge variant={activityVariant(u.activityLevel)}>
                      {activityLabel(u.activityLevel)}
                    </StatusBadge>
                  </td>
                  <td className="px-4 py-2.5 text-muted-foreground">{u.createdAt?.split("T")[0] ?? "-"}</td>
                  <td className="px-4 py-2.5">
                    <button
                      onClick={() => handleToggleStatus(u)}
                      className={`rounded px-3 py-1 text-[12px] font-medium transition-colors ${
                        u.status === 1 ? "bg-red-500/10 text-red-600 hover:bg-red-500/20" : "bg-emerald-500/10 text-emerald-600 hover:bg-emerald-500/20"
                      }`}
                    >
                      {u.status === 1 ? "禁用" : "启用"}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {filtered.length === 0 && (
          <p className="p-8 text-center text-sm text-muted-foreground">{search ? "无匹配用户" : "暂无用户数据"}</p>
        )}
      </div>

      {/* User Detail Modal — Overlay 原语（进出场+Esc+焦点陷阱），加载态在面板内呈现 */}
      <Overlay
        open={!!detailUser}
        onClose={() => setDetailUser(null)}
        label="用户详情"
        contentClassName="w-full max-w-lg rounded-[14px] border border-border bg-card shadow-lg"
      >
        {detailLoading ? (
          <div className="flex items-center justify-center py-16">
            <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
          </div>
        ) : detailUser ? (
          <>
            <div className="flex items-center justify-between border-b border-border/50 px-5 py-4">
              <div className="flex items-center gap-3">
                <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-primary text-base font-bold text-primary-foreground">
                  {(detailUser.displayName ?? detailUser.username).charAt(0)}
                </div>
                <div>
                  <h3 className="font-semibold">{detailUser.displayName ?? detailUser.username}</h3>
                  <p className="text-[12px] text-muted-foreground">@{detailUser.username} · {detailUser.email}</p>
                </div>
              </div>
              <button onClick={() => setDetailUser(null)} className="rounded-md p-1 hover:bg-muted">
                <X className="h-4 w-4 text-muted-foreground" />
              </button>
            </div>
            <div className="px-5 py-4 space-y-4">
              {/* Activity Summary */}
              <div className="grid grid-cols-3 gap-3">
                <div className="rounded-md border border-border/50 bg-muted/30 p-3 text-center">
                  <div className="flex items-center justify-center gap-1"><Brain className="h-3.5 w-3.5 text-muted-foreground" /></div>
                  <div className="mt-1 text-lg font-bold tabular-nums">{detailUser.recentQuizAttempts}</div>
                  <div className="text-[11px] text-muted-foreground">30 天测验</div>
                </div>
                <div className="rounded-md border border-border/50 bg-muted/30 p-3 text-center">
                  <div className="flex items-center justify-center gap-1"><Zap className="h-3.5 w-3.5 text-muted-foreground" /></div>
                  <div className="mt-1 text-lg font-bold tabular-nums">{detailUser.recentFlashcardReviews}</div>
                  <div className="text-[11px] text-muted-foreground">30 天闪卡</div>
                </div>
                <div className="rounded-md border border-border/50 bg-muted/30 p-3 text-center">
                  <div className="flex items-center justify-center gap-1"><MessageSquare className="h-3.5 w-3.5 text-muted-foreground" /></div>
                  <div className="mt-1 text-lg font-bold tabular-nums">{detailUser.recentChatExchanges}</div>
                  <div className="text-[11px] text-muted-foreground">30 天对话</div>
                </div>
              </div>
              {/* Documents */}
              <div>
                <h4 className="mb-2 flex items-center gap-1.5 text-[12px] font-semibold">
                  <FileText className="h-3.5 w-3.5" />
                  文档列表 ({detailUser.documents.length})
                </h4>
                <div className="max-h-[200px] overflow-y-auto space-y-1">
                  {detailUser.documents.length === 0 ? (
                    <p className="text-[12px] text-muted-foreground py-2">暂无文档</p>
                  ) : (
                    detailUser.documents.map((doc) => (
                      <div key={doc.docId} className="flex items-center justify-between rounded-md border border-border/50 px-3 py-2 text-[12px]">
                        <span className="truncate font-medium">{doc.title}</span>
                        <span className="ml-2 shrink-0 text-muted-foreground">
                          {doc.fileType?.toUpperCase()} · {doc.fileSize ? formatSize(doc.fileSize) : "-"}
                        </span>
                      </div>
                    ))
                  )}
                </div>
              </div>
            </div>
          </>
        ) : null}
      </Overlay>
      {confirmDialog}
    </div>
  );
}
