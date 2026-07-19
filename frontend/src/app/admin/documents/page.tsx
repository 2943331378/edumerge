"use client";

import { useEffect, useState } from "react";
import { listAdminDocuments, type AdminDocument } from "@/lib/api";
import { StatusBadge } from "@/components/admin/StatusBadge";
import { Search, FileText } from "lucide-react";

const fileTypeLabel = (t: string) => (t ?? "unknown").toUpperCase();

const statusVariant = (s: string) => {
  if (s === "COMPLETED") return "green" as const;
  if (s === "PROCESSING" || s === "UPLOADING") return "yellow" as const;
  if (s === "FAILED") return "red" as const;
  return "slate" as const;
};

const statusLabel = (s: string) => {
  switch (s) {
    case "COMPLETED": return "已完成";
    case "PROCESSING": return "处理中";
    case "UPLOADING": return "上传中";
    case "FAILED": return "失败";
    default: return s;
  }
};

const formatSize = (bytes: number) => {
  if (bytes < 1024) return bytes + " B";
  if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + " KB";
  return (bytes / (1024 * 1024)).toFixed(1) + " MB";
};

export default function AdminDocumentsPage() {
  const [docs, setDocs] = useState<AdminDocument[]>([]);
  const [filtered, setFiltered] = useState<AdminDocument[]>([]);
  const [search, setSearch] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    listAdminDocuments()
      .then((d) => { setDocs(d); setFiltered(d); })
      .catch((e) => setError(e instanceof Error ? e.message : "加载失败"))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    const q = search.toLowerCase();
    setFiltered(docs.filter((d) =>
      d.fileName.toLowerCase().includes(q) ||
      d.username.toLowerCase().includes(q) ||
      (d.title ?? "").toLowerCase().includes(q)
    ));
  }, [search, docs]);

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
        <div className="flex items-center gap-4">
          <div className="flex items-center gap-2 text-sm">
            <FileText className="h-4 w-4 text-muted-foreground" />
            <span className="text-muted-foreground">总计</span>
            <span className="text-[28px] font-bold tabular-nums">{docs.length}</span>
            <span className="text-muted-foreground">个文档</span>
          </div>
        </div>
        <div className="relative">
          <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
          <input
            type="text" placeholder="搜索文件名或用户名..."
            value={search} onChange={(e) => setSearch(e.target.value)}
            className="h-10 w-72 rounded-md border border-border bg-card pl-10 pr-4 text-[13px] outline-none placeholder:text-muted-foreground/60 focus:border-primary/40 focus:ring-1 focus:ring-primary/20"
          />
        </div>
      </div>

      <div className="overflow-hidden rounded-[10px] border border-border bg-card shadow-sm">
        <div className="overflow-x-auto">
          <table className="w-full text-[13px] tabular-nums">
            <thead>
              <tr className="bg-muted/50 text-left text-[11px] font-medium uppercase tracking-wider text-muted-foreground">
                <th className="px-4 py-2.5">文档名</th>
                <th className="px-4 py-2.5">所属用户</th>
                <th className="px-4 py-2.5">类型</th>
                <th className="px-4 py-2.5">大小</th>
                <th className="px-4 py-2.5">状态</th>
                <th className="px-4 py-2.5">上传日期</th>
              </tr>
            </thead>
            <tbody>
              {filtered.map((d) => (
                <tr key={d.id} className="border-b border-border/50 hover:bg-muted/30">
                  <td className="px-4 py-2.5 font-medium max-w-[260px] truncate">
                    {d.title}
                  </td>
                  <td className="px-4 py-2.5 text-muted-foreground">{d.username}</td>
                  <td className="px-4 py-2.5">
                    <span className="text-[11px] font-mono text-muted-foreground">
                      {fileTypeLabel(d.fileType)}
                    </span>
                  </td>
                  <td className="px-4 py-2.5 text-muted-foreground">
                    {d.fileSize ? formatSize(d.fileSize) : "-"}
                  </td>
                  <td className="px-4 py-2.5">
                    <StatusBadge variant={statusVariant(d.status)}>
                      {statusLabel(d.status)}
                    </StatusBadge>
                  </td>
                  <td className="px-4 py-2.5 text-muted-foreground">
                    {d.createdAt?.split("T")[0] ?? "-"}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {filtered.length === 0 && (
          <p className="p-8 text-center text-sm text-muted-foreground">
            {search ? "无匹配文档" : "暂无文档数据"}
          </p>
        )}
      </div>
    </div>
  );
}
