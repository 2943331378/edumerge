"use client";

import { useEffect, useState } from "react";
import { getStats, getAiUsage, getStorageInfo, type AiUsageItem, type StorageInfo } from "@/lib/api";
import { StatusBadge } from "@/components/admin/StatusBadge";
import { Server, Database, Cpu, HardDrive, Brain, FileText, Zap, BarChart3 } from "lucide-react";

const formatSize = (bytes: number) => {
  if (bytes < 1024) return bytes + " B";
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + " KB";
  return (bytes / (1024 * 1024)).toFixed(1) + " MB";
};

interface ServiceItem {
  name: string; version: string; status: "running" | "warning" | "down";
  detail: string; icon: React.ReactNode;
}

export default function AdminSystemPage() {
  const [stats, setStats] = useState<Record<string, number> | null>(null);
  const [aiUsage, setAiUsage] = useState<AiUsageItem[]>([]);
  const [storage, setStorage] = useState<StorageInfo | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    Promise.all([getStats().catch(() => null), getAiUsage().catch(() => [] as AiUsageItem[]), getStorageInfo().catch(() => null)])
      .then(([s, a, st]) => {
        if (s) {
          const m = s.dataAssetMetrics;
          setStats({ documents: m.totalDocuments, chars: m.totalCharsProcessed, decks: m.totalDecks,
            mindMaps: m.totalMindMaps, notes: m.totalStudyNotes, flashcards: m.totalFlashcards,
            quizzes: m.totalQuizzes, chats: m.totalChatExchanges, coverage: Math.round((m.vectorCoverageRate ?? 1) * 100) });
        }
        setAiUsage(a);
        setStorage(st);
      })
      .catch(() => {})
      .finally(() => setLoading(false));
  }, []);

  // 预期配置（非实时检测，后续接入 health-check API）
  const services: ServiceItem[] = [
    { name: "Spring Boot 后端", version: "3.2.4 · 端口 8085", status: "running", detail: "运行中", icon: <Server className="h-4 w-4" /> },
    { name: "Milvus 向量库", version: "v2.6.0", status: "running", detail: `${stats?.documents ?? "-"} 文档已向量化`, icon: <Database className="h-4 w-4" /> },
    { name: "MySQL 数据库", version: "宿主机 3306", status: "running", detail: "正常", icon: <HardDrive className="h-4 w-4" /> },
    { name: "Redis 缓存", version: "7.4.0", status: "running", detail: "端口 26739", icon: <Cpu className="h-4 w-4" /> },
    { name: "RabbitMQ", version: "3.13.6", status: "running", detail: "端口 5672", icon: <Server className="h-4 w-4" /> },
    { name: "Next.js 前端", version: "16.2.4", status: "running", detail: "端口 3000", icon: <Server className="h-4 w-4" /> },
  ];

  if (loading) {
    return <div className="h-[200px] animate-pulse rounded-[10px] bg-muted" />;
  }

  return (
    <div className="space-y-6">
      {/* Service Status */}
      <div>
        <h2 className="mb-4 flex items-center gap-2 text-[15px] font-semibold">服务状态 <span className="text-[11px] font-normal text-muted-foreground/60">预期配置</span></h2>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3">
          {services.map((svc) => (
            <div key={svc.name} className="flex items-center gap-3 rounded-[10px] border border-border bg-card p-4 shadow-sm">
              <div className={`h-2.5 w-2.5 shrink-0 rounded-full ${svc.status === "running" ? "bg-emerald-500 shadow-[0_0_10px_-3px] shadow-emerald-500/25" : svc.status === "warning" ? "animate-pulse bg-amber-500" : "bg-red-500"}`} />
              <div className="flex-1 min-w-0">
                <div className="flex items-center gap-2">
                  <span className="font-medium text-[13px]">{svc.name}</span>
                  <StatusBadge variant={svc.status === "running" ? "green" : svc.status === "warning" ? "yellow" : "red"}>
                    {svc.detail}
                  </StatusBadge>
                </div>
                <p className="mt-0.5 text-[11px] text-muted-foreground">{svc.version}</p>
              </div>
            </div>
          ))}
        </div>
      </div>

      {/* Data Assets */}
      {stats && (
        <div>
          <h2 className="mb-4 flex items-center gap-2 text-[15px] font-semibold"><BarChart3 className="h-4 w-4" />数据资产概况</h2>
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            {[
              ["文档", stats.documents], ["卡片组", stats.decks], ["思维导图", stats.mindMaps], ["学习笔记", stats.notes],
              ["闪卡", stats.flashcards], ["测验题", stats.quizzes], ["AI 对话", stats.chats], ["向量覆盖率", stats.coverage + "%"],
            ].map(([label, val]) => (
              <div key={label} className="rounded-[10px] border border-border bg-card p-4 shadow-sm">
                <div className="text-[11px] text-muted-foreground">{label}</div>
                <div className="mt-1 text-base font-bold tabular-nums">{val}</div>
              </div>
            ))}
          </div>
        </div>
      )}

      {/* AI Usage + Storage (2-col) */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        {/* AI Usage */}
        <div className="rounded-[10px] border border-border bg-card shadow-sm">
          <div className="flex items-center justify-between border-b border-border/50 px-5 py-4">
            <h2 className="flex items-center gap-2 text-[13px] font-semibold"><Brain className="h-4 w-4" />AI 生成用量（按用户）</h2>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-[13px] tabular-nums">
              <thead>
                <tr className="bg-muted/50 text-left text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                  <th className="px-4 py-2.5">用户</th>
                  <th className="px-4 py-2.5">闪卡</th>
                  <th className="px-4 py-2.5">测验</th>
                  <th className="px-4 py-2.5">导图</th>
                  <th className="px-4 py-2.5">笔记</th>
                  <th className="px-4 py-2.5">对话</th>
                </tr>
              </thead>
              <tbody>
                {aiUsage.length === 0 ? (
                  <tr><td colSpan={6} className="p-6 text-center text-sm text-muted-foreground">暂无数据</td></tr>
                ) : (
                  aiUsage.slice(0, 8).map((u) => (
                    <tr key={u.userId} className="border-b border-border/50 hover:bg-muted/30">
                      <td className="px-4 py-2.5 font-medium">{u.displayName ?? u.username}</td>
                      <td className="px-4 py-2.5">{u.totalFlashcards}</td>
                      <td className="px-4 py-2.5">{u.totalQuizzes}</td>
                      <td className="px-4 py-2.5">{u.totalMindMaps}</td>
                      <td className="px-4 py-2.5">{u.totalStudyNotes}</td>
                      <td className="px-4 py-2.5">{u.totalChatExchanges}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>

        {/* Storage */}
        <div className="rounded-[10px] border border-border bg-card shadow-sm">
          <div className="flex items-center justify-between border-b border-border/50 px-5 py-4">
            <h2 className="flex items-center gap-2 text-[13px] font-semibold"><HardDrive className="h-4 w-4" />存储用量</h2>
          </div>
          <div className="p-5 space-y-4">
            {storage ? (
              <>
                {/* Disk overview */}
                <div className="grid grid-cols-3 gap-3">
                  <div className="rounded-md border border-border/50 bg-muted/30 p-3 text-center">
                    <div className="text-[11px] text-muted-foreground">上传目录</div>
                    <div className="mt-1 text-lg font-bold tabular-nums">{storage.uploadDirSizeFormatted}</div>
                  </div>
                  <div className="rounded-md border border-border/50 bg-muted/30 p-3 text-center">
                    <div className="text-[11px] text-muted-foreground">磁盘已用</div>
                    <div className="mt-1 text-lg font-bold tabular-nums">{storage.usedDisk ?? "-"}</div>
                  </div>
                  <div className="rounded-md border border-border/50 bg-muted/30 p-3 text-center">
                    <div className="text-[11px] text-muted-foreground">磁盘可用</div>
                    <div className="mt-1 text-lg font-bold tabular-nums">{storage.freeDisk ?? "-"}</div>
                  </div>
                </div>
                {/* Per-user storage */}
                <div>
                  <h4 className="mb-2 text-[12px] font-semibold">用户存储分布</h4>
                  <div className="max-h-[200px] overflow-y-auto space-y-1">
                    {storage.perUser.length === 0 ? (
                      <p className="text-[12px] text-muted-foreground py-2">暂无数据</p>
                    ) : (
                      storage.perUser.slice(0, 10).map((u) => (
                        <div key={u.userId} className="flex items-center justify-between rounded-md border border-border/50 px-3 py-2 text-[12px]">
                          <span className="font-medium">{u.displayName ?? u.username}</span>
                          <span className="text-muted-foreground">{formatSize(u.totalSize)} · {u.fileCount} 个文件</span>
                        </div>
                      ))
                    )}
                  </div>
                </div>
              </>
            ) : (
              <p className="text-sm text-muted-foreground py-4 text-center">加载失败</p>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
