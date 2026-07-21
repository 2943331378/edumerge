"use client";

import { useEffect, useState, useCallback } from "react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/skeleton";
import {
  Lightbulb, Sparkles, RefreshCw, AlertCircle,
  ArrowRight, BookOpen, Loader2, ChevronDown,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { getStoredToken } from "@/lib/auth-context";

const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "/api";

function authHeaders(): Record<string, string> {
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (typeof window !== "undefined") {
    const token = getStoredToken();
    if (token) headers["Authorization"] = `Bearer ${token}`;
  }
  return headers;
}

interface ConceptRecommendation {
  conceptId: number;
  conceptName: string;
  explanation: string;
  estimatedMinutes: number;
  priority: number;
  masteryScore: number;
  downstreamImpact: number;
}

export default function AgentRecommendationCard() {
  const [recommendations, setRecommendations] = useState<ConceptRecommendation[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [generating, setGenerating] = useState(false);
  const [expanded, setExpanded] = useState(false);

  const fetchRecommendations = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await fetch(`${BASE}/agent/recommendations`, {
        headers: authHeaders(),
      });
      const json = await res.json();
      if (json.code === 0 && json.data) {
        setRecommendations(json.data.recommendations || []);
      }
    } catch (e) {
      setError("加载推荐失败");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchRecommendations();
  }, [fetchRecommendations]);

  const handleGenerate = useCallback(async () => {
    setGenerating(true);
    setError(null);
    try {
      const response = await fetch(`${BASE}/agent/plan`, {
        method: "POST",
        headers: authHeaders(),
        body: JSON.stringify({ trigger: "manual" }),
      });

      if (!response.ok || !response.body) {
        setError("Agent 请求失败");
        setGenerating(false);
        return;
      }

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = "";
      let running = true;

      while (running) {
        const { done, value } = await reader.read();
        if (done) break;

        buffer += decoder.decode(value, { stream: true });
        const lines = buffer.split("\n");
        buffer = lines.pop() || "";

        for (const line of lines) {
          if (!line.startsWith("data:") || line.includes("[DONE]")) continue;
          try {
            const data = JSON.parse(line.slice(5));
            if (data.event === "done") {
              running = false;
              setTimeout(async () => {
                await fetchRecommendations();
                setGenerating(false);
              }, 2000);
            } else if (data.event === "error") {
              setError(data.message || "生成失败");
              setGenerating(false);
              running = false;
            }
          } catch { /* ignore parse errors */ }
        }
      }
    } catch (e) {
      setError("网络错误");
      setGenerating(false);
    }
  }, [fetchRecommendations]);

  const getPriorityColor = (p: number) => p === 1 ? "text-red-400 bg-red-500/10" : "text-amber-400 bg-amber-500/10";
  const getMasteryColor = (s: number) => s < 0.5 ? "text-red-400" : s < 0.8 ? "text-amber-400" : "text-green-400";

  return (
    <Card className="border-border/50">
      <CardHeader
        className="pb-3 cursor-pointer select-none"
        onClick={() => setExpanded((v) => !v)}
      >
        <div className="flex items-center justify-between">
          <CardTitle className="text-base flex items-center gap-2">
            <Sparkles className="size-4 text-amber-400" />
            AI 学习推荐
          </CardTitle>
          <div className="flex items-center gap-1">
            {expanded && (
              <Button
                variant="ghost"
                size="sm"
                disabled={generating}
                onClick={(e) => { e.stopPropagation(); handleGenerate(); }}
                className="h-8 text-xs gap-1"
              >
                {generating ? (
                  <Loader2 className="size-3 animate-spin" />
                ) : (
                  <RefreshCw className="size-3" />
                )}
                {generating ? "分析中..." : "刷新分析"}
              </Button>
            )}
            <ChevronDown
              className={cn(
                "size-4 text-muted-foreground transition-transform duration-200",
                expanded && "rotate-180",
              )}
            />
          </div>
        </div>
      </CardHeader>
      {expanded && (
        <CardContent className="space-y-3">
          {loading ? (
            <div className="space-y-2">
              <Skeleton className="h-16 w-full" />
              <Skeleton className="h-16 w-full" />
              <Skeleton className="h-16 w-full" />
            </div>
          ) : error ? (
            <div className="flex flex-col items-center gap-2 py-4 text-center">
              <AlertCircle className="size-6 text-muted-foreground" />
              <p className="text-sm text-muted-foreground">{error}</p>
              <Button variant="outline" size="sm" onClick={fetchRecommendations}>
                重试
              </Button>
            </div>
          ) : recommendations.length === 0 ? (
            <div className="flex flex-col items-center gap-2 py-6 text-center">
              <Lightbulb className="size-8 text-muted-foreground/40" />
              <p className="text-sm text-muted-foreground">完成一次测验后，AI 会为你分析薄弱点</p>
              <p className="text-xs text-muted-foreground/60">点击"刷新分析"立即诊断</p>
            </div>
          ) : (
            recommendations.map((r) => (
              <div
                key={r.conceptId}
                className="flex items-start gap-3 p-3 rounded-lg border border-border/50 hover:border-border transition-colors cursor-pointer"
              >
                <div className="flex-1 min-w-0">
                  <div className="flex items-center gap-2 mb-1">
                    <Badge variant="secondary" className={cn("text-xs px-1.5 py-0", getPriorityColor(r.priority))}>
                      P{r.priority}
                    </Badge>
                    <span className="text-sm font-medium truncate">{r.conceptName}</span>
                    <span className={cn("text-xs", getMasteryColor(r.masteryScore))}>
                      {Math.round(r.masteryScore * 100)}%
                    </span>
                  </div>
                  <p className="text-xs text-muted-foreground line-clamp-2 mb-1.5">{r.explanation}</p>
                  <div className="flex items-center gap-3 text-xs text-muted-foreground/60">
                    <span className="flex items-center gap-1">
                      <BookOpen className="size-3" />
                      {r.downstreamImpact} 个关联概念
                    </span>
                    <span>约 {r.estimatedMinutes} 分钟</span>
                  </div>
                </div>
                <Button variant="ghost" size="icon" className="size-8 shrink-0 mt-1">
                  <ArrowRight className="size-4" />
                </Button>
              </div>
            ))
          )}
        </CardContent>
      )}
    </Card>
  );
}
