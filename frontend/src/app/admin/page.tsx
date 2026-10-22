"use client";

import { useEffect, useState } from "react";
import {
  listAdminUsers,
  listAdminActivity,
  getStats,
  splitApiError,
  type AdminUser,
  type AdminActivityEvent,
  type StatsResponse,
} from "@/lib/api";
import { cn } from "@/lib/utils";
import { StatCard } from "@/components/admin/StatCard";
import { StatusBadge } from "@/components/admin/StatusBadge";
import { StateBlock } from "@/components/ui/state-block";
import { Users, FileText, MessageSquare, Zap } from "lucide-react";

export default function AdminDashboard() {
  const [users, setUsers] = useState<AdminUser[]>([]);
  const [activity, setActivity] = useState<AdminActivityEvent[]>([]);
  const [stats, setStats] = useState<StatsResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    async function load() {
      try {
        const [u, a, s] = await Promise.all([
          listAdminUsers(),
          listAdminActivity(),
          getStats(),
        ]);
        setUsers(u);
        setActivity(a);
        setStats(s);
      } catch (e) {
        setError(e instanceof Error ? e.message : "加载失败");
      } finally {
        setLoading(false);
      }
    }
    load();
  }, []);

  if (loading) {
    return (
      <div className="space-y-6">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
          {Array.from({ length: 4 }).map((_, i) => (
            <div key={i} className="h-[104px] animate-pulse rounded-[10px] bg-muted" />
          ))}
        </div>
      </div>
    );
  }

  if (error) {
    const { text, traceId } = splitApiError(error);
    return (
      <StateBlock
        variant="error"
        title={text}
        description="管理端数据加载失败，请重试；若持续失败请携错误编号联系运维"
        traceId={traceId}
        onRetry={() => window.location.reload()}
      />
    );
  }

  const activeUsers = users.filter((u) => u.activityLevel === "active").length;
  const totalDocs = stats?.dataAssetMetrics?.totalDocuments ?? users.reduce((s, u) => s + u.docCount, 0);
  const totalChatExchanges = stats?.dataAssetMetrics?.totalChatExchanges ?? 0;

  const activityLabel = (level: string) => {
    switch (level) {
      case "active": return "green" as const;
      case "uploaded": return "yellow" as const;
      case "none": return "slate" as const;
      default: return "slate" as const;
    }
  };

  const activityText = (level: string) => {
    switch (level) {
      case "active": return "活跃";
      case "uploaded": return "仅上传";
      case "none": return "无活动";
      default: return "未知";
    }
  };

  const eventColor = (type: string) => {
    switch (type) {
      case "upload": return "bg-accent-info";
      case "quiz": return "bg-accent-warning";
      case "flashcard": return "bg-primary";
      case "chat": return "bg-primary";
      default: return "bg-muted-foreground";
    }
  };

  return (
    <div className="space-y-6">
      {/* Stat Cards */}
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard
          label="注册用户"
          value={users.length}
          change={{ value: "共 " + users.length + " 人", direction: "neutral" }}
          icon={<Users className="h-4 w-4" />}
        />
        <StatCard
          label="活跃用户（14 日）"
          value={activeUsers}
          change={{
            value: activeUsers > 0 ? "有学习行为" : "暂无活跃用户",
            direction: activeUsers > 0 ? "up" : "down",
          }}
          icon={<Zap className="h-4 w-4" />}
        />
        <StatCard
          label="文档总量"
          value={totalDocs}
          icon={<FileText className="h-4 w-4" />}
        />
        <StatCard
          label="AI 对话"
          value={totalChatExchanges}
          icon={<MessageSquare className="h-4 w-4" />}
        />
      </div>

      {/* 2-column */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {/* Recent Users */}
        <div className="rounded-[10px] border border-border bg-card shadow-sm">
          <div className="flex items-center justify-between border-b border-border/50 px-5 py-4">
            <h2 className="text-[13px] font-semibold">最近注册用户</h2>
            <StatusBadge variant="brand">共 {users.length} 人</StatusBadge>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-[13px] tabular-nums">
              <thead>
                <tr className="bg-muted/50 text-left text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                  <th className="px-4 py-2.5">用户</th>
                  <th className="px-4 py-2.5">文档</th>
                  <th className="px-4 py-2.5">注册</th>
                  <th className="px-4 py-2.5">状态</th>
                </tr>
              </thead>
              <tbody>
                {users.slice(0, 5).map((u) => (
                  <tr key={u.id} className="border-b border-border/50 hover:bg-muted/30">
                    <td className="px-4 py-2.5">
                      <div className="flex items-center gap-2.5">
                        <div
                          className={cn(
                            "flex h-7 w-7 shrink-0 items-center justify-center rounded-md text-[11px] font-semibold text-white",
                            u.activityLevel === "active" ? "bg-primary" : "bg-muted-foreground",
                          )}
                        >
                          {(u.displayName ?? u.username).charAt(0)}
                        </div>
                        <div>
                          <span className="font-medium">{u.username}</span>
                          {u.displayName && (
                            <span className="ml-1 text-[11px] text-muted-foreground">
                              {u.displayName}
                            </span>
                          )}
                        </div>
                      </div>
                    </td>
                    <td className="px-4 py-2.5">
                      {u.docCount > 0 ? (
                        <span>
                          {u.docCount}{" "}
                          {u.activityLevel === "active" && (
                            <StatusBadge variant="green">活跃</StatusBadge>
                          )}
                        </span>
                      ) : (
                        <span className="text-muted-foreground">0</span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 text-muted-foreground">
                      {u.createdAt?.split("T")[0] ?? "-"}
                    </td>
                    <td className="px-4 py-2.5">
                      <StatusBadge variant={activityLabel(u.activityLevel)}>
                        {activityText(u.activityLevel)}
                      </StatusBadge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>

        {/* Activity Timeline */}
        <div className="rounded-[10px] border border-border bg-card shadow-sm">
          <div className="flex items-center justify-between border-b border-border/50 px-5 py-4">
            <h2 className="text-[13px] font-semibold">最近活动</h2>
            <span className="text-[11px] text-muted-foreground">全局</span>
          </div>
          <div className="p-5">
            {activity.length === 0 ? (
              <p className="text-center text-sm text-muted-foreground py-8">
                近期无全局活动记录
              </p>
            ) : (
              <div className="space-y-0">
                {activity.slice(0, 8).map((ev, i) => (
                  <div
                    key={i}
                    className="flex gap-3 border-b border-border/50 py-2.5 last:border-b-0"
                  >
                    <div
                      className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${eventColor(ev.type)}`}
                    />
                    <div className="flex-1 min-w-0">
                      <p className="text-[13px] leading-relaxed">
                        <strong>{ev.username}</strong> {ev.description}
                      </p>
                      <p className="mt-0.5 text-[11px] text-muted-foreground">
                        {ev.time}
                      </p>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
