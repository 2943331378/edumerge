"use client";

import { useEffect, useState, useCallback, useMemo, useRef } from "react";
import { Button } from "@/components/ui/button";
import { ScrollArea } from "@/components/ui/scroll-area";
import { Badge } from "@/components/ui/badge";
import { Input } from "@/components/ui/input";
import { cn } from "@/lib/utils";
import { toast } from "sonner";
import {
  getKnowledgeGraph, generateKnowledgeGraph,
  getConceptDetail, getConceptDocuments,
  type KnowledgeGraphData, type ConceptNode,
  type ConceptDetail, type ConceptDocSource,
} from "@/lib/api";
import {
  GitBranch, Sparkles, Loader2, RotateCw, Search,
  X, FileText, MessageSquare, ArrowUpRight,
} from "lucide-react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import rehypeSanitize from "rehype-sanitize";
import dynamic from "next/dynamic";
import { useTheme } from "next-themes";

// Dynamic import to avoid SSR issues with canvas
const ForceGraph2D = dynamic(() => import("react-force-graph-2d"), { ssr: false });

interface Props {
  sessions: { id: number; fileName?: string | null; title: string; docId: number }[];
  onSelectSession: (sessionId: number) => void;
  onOpenChat: (contextHint: string) => void;
  /** 学科模式：点击概念来源文档 → 直接按 docId 打开学习（优先于 onSelectSession） */
  onSelectDocument?: (docId: number) => void;
  /** 学科空间 ID：有值时展示学科范围概念子图，生成也只针对学科内文档 */
  subjectId?: number | null;
}

type GraphNode = {
  id: number;
  name: string;
  val: number;
  color: string;
  conceptId: number;
  importance: number;
  docCount: number;
  x?: number;
  y?: number;
};

type GraphLink = {
  source: number | GraphNode;
  target: number | GraphNode;
  color: string;
  label: string;
  strength: number;
};

// 语义化辅色 — 与 globals.css --accent-* 变量对应的 hex 值（canvas 不支持 oklch）
const ACCENT = {
  warm:    { light: "#b5573a", dark: "#cc8468" },   // --accent-warm  oklch(0.55 0.18 40)
  amber:   { light: "#b08020", dark: "#c4a04e" },   // --accent-amber oklch(0.55 0.16 75)
  rose:    { light: "#b53a5a", dark: "#cc6880" },   // --accent-rose  oklch(0.55 0.18 15)
  teal:    { light: "#1a8a78", dark: "#4eaa98" },   // --accent-teal  oklch(0.50 0.14 175)
  slate:   { light: "#6e7681", dark: "#8b949e" },   // --accent-slate oklch(0.55 0.03 260)
  purple:  { light: "#7a52b5", dark: "#a080cc" },   // --accent-purple oklch(0.52 0.18 300)
  destructive: { light: "#c94040", dark: "#e06060" },
};

function getNodeColor(docCount: number, isDark: boolean): string {
  const mode = isDark ? "dark" : "light";
  if (docCount >= 4) return ACCENT.amber[mode];
  if (docCount >= 2) return ACCENT.teal[mode];
  return ACCENT.warm[mode];
}

function getLinkColor(type: string, isDark: boolean): string {
  const mode = isDark ? "dark" : "light";
  const colors: Record<string, string> = {
    IS_A: ACCENT.purple[mode],
    PART_OF: ACCENT.teal[mode],
    RELATES_TO: ACCENT.slate[mode],
    PREREQUISITE: ACCENT.rose[mode],
    CONTRADICTS: ACCENT.destructive[mode],
    APPLIES_TO: ACCENT.amber[mode],
  };
  return colors[type] ?? ACCENT.slate[mode];
}

const RELATION_LABELS: Record<string, string> = {
  IS_A: "是一种", PART_OF: "组成部分", RELATES_TO: "相关",
  PREREQUISITE: "前置知识", CONTRADICTS: "矛盾", APPLIES_TO: "应用",
};

// Label collision detection — reset per animation frame
let _labelRects: { x: number; y: number; w: number; h: number }[] = [];
let _lastFrameTime = 0;

export function KnowledgeGraphPage({ sessions, onSelectSession, onOpenChat, onSelectDocument, subjectId = null }: Props) {
  const { resolvedTheme } = useTheme();
  const isDark = resolvedTheme === "dark";
  const [graphData, setGraphData] = useState<KnowledgeGraphData | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(false);
  const [retryCount, setRetryCount] = useState(0);
  const [generating, setGenerating] = useState(false);

  const [selectedNode, setSelectedNode] = useState<ConceptNode | null>(null);
  const [selectedDetail, setSelectedDetail] = useState<ConceptDetail | null>(null);
  const [selectedDocs, setSelectedDocs] = useState<ConceptDocSource[]>([]);
  const [detailLoading, setDetailLoading] = useState(false);

  const [searchQuery, setSearchQuery] = useState("");
  const [filterDocId, setFilterDocId] = useState<number | null>(null);
  const [dragOffset, setDragOffset] = useState(0);
  const dragOffsetRef = useRef(0);
  const dragStartY = useRef(0);
  const isDragging = useRef(false);
  const drawerRef = useRef<HTMLDivElement>(null);
  const [showConceptList, setShowConceptList] = useState(false);

  // Load existing graph（学科模式加载学科范围子图）
  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    const load = async () => {
      try {
        const data = await getKnowledgeGraph(subjectId ?? undefined);
        if (!cancelled) { setGraphData(data); setLoadError(false); }
      } catch (err) {
        if (cancelled) return;
        // 主动取消（切页/切学科）不算失败，静默
        if ((err as Error)?.name === "AbortError") return;
        if (!cancelled) { setLoadError(true); toast.error("加载知识图谱失败"); }
      }
      if (!cancelled) setLoading(false);
    };
    load();
    return () => { cancelled = true; };
  }, [retryCount, subjectId]);

  // Doc filter options
  const docOptions = useMemo(() => {
    const seen = new Set<number>();
    return sessions.filter((s) => {
      if (seen.has(s.docId)) return false;
      seen.add(s.docId);
      return true;
    });
  }, [sessions]);

  // Doc filter: filter nodes by which documents they appear in
  const docFilteredNodeIds = useMemo(() => {
    if (filterDocId == null || !graphData) return null;
    return new Set(
      graphData.concepts
        .filter((c) => (c as unknown as { documentIds?: number[] }).documentIds?.includes(filterDocId))
        .map((c) => c.id)
    );
  }, [filterDocId, graphData]);

  // Transform data for force graph
  const fgData = useMemo(() => {
    if (!graphData) return { nodes: [] as GraphNode[], links: [] as GraphLink[] };

    let nodes = graphData.concepts.map((c) => ({
      id: c.id,
      name: c.name,
      val: Math.max(3, (c.importance ?? 5) * 1.5),
      color: getNodeColor(c.documentCount, isDark),
      conceptId: c.id,
      importance: c.importance,
      docCount: c.documentCount,
    }));

    if (searchQuery) {
      const q = searchQuery.toLowerCase();
      nodes = nodes.filter((n) => n.name.toLowerCase().includes(q));
    }

    if (docFilteredNodeIds) {
      nodes = nodes.filter((n) => docFilteredNodeIds.has(n.id));
    }

    const nodeIds = new Set(nodes.map(n => n.id));
    const links: GraphLink[] = graphData.relationships
      .filter(r => nodeIds.has(r.sourceConceptId) && nodeIds.has(r.targetConceptId))
      .map((r) => ({
        source: r.sourceConceptId,
        target: r.targetConceptId,
        color: getLinkColor(r.relationshipType, isDark),
        label: r.relationshipType,
        strength: r.strength,
      }));

    return { nodes, links };
  }, [graphData, searchQuery, docFilteredNodeIds, isDark]);

  const handleGenerate = async () => {
    setGenerating(true);
    try {
      const data = await generateKnowledgeGraph(subjectId ?? undefined);
      setGraphData(data);
      setSelectedNode(null);
      toast.success(`知识图谱生成完成: ${data.concepts.length} 个概念, ${data.relationships.length} 条关系`);
    } catch (err) {
      const e = err as Error;
      // 主动取消/离开页面：静默；超时与真实错误：给出可读提示
      if (e?.name !== "AbortError") {
        toast.error(e?.message || "生成失败", { duration: 6000 });
      }
    }
    setGenerating(false);
  };

  const handleNodeClick = useCallback(async (node: GraphNode) => {
    setDetailLoading(true);
    setSelectedNode({ id: node.conceptId, name: node.name, importance: node.importance, documentCount: node.docCount });
    try {
      const [detail, docs] = await Promise.all([
        getConceptDetail(node.conceptId),
        getConceptDocuments(node.conceptId),
      ]);
      setSelectedDetail(detail);
      setSelectedDocs(docs);
    } catch { toast.error("加载概念详情失败"); }
    setDetailLoading(false);
  }, []);

  const handleDocumentClick = (sessionId?: number, docId?: number) => {
    // 学科模式优先按 docId 打开学习；单文档模式沿用 sessionId
    if (onSelectDocument && docId) {
      onSelectDocument(docId);
      return;
    }
    if (sessionId) {
      onSelectSession(sessionId);
    }
  };

  // Focus trap + Escape for mobile drawer
  useEffect(() => {
    if (!selectedNode || !drawerRef.current) return;
    const panel = drawerRef.current;
    const focusable = panel.querySelectorAll<HTMLElement>(
      'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
    );
    if (focusable.length > 0) focusable[0].focus();

    const handleKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        setSelectedNode(null);
        return;
      }
      if (e.key !== "Tab") return;
      const els = panel.querySelectorAll<HTMLElement>(
        'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
      );
      if (els.length === 0) return;
      const first = els[0];
      const last = els[els.length - 1];
      if (e.shiftKey && document.activeElement === first) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && document.activeElement === last) {
        e.preventDefault();
        first.focus();
      }
    };
    window.addEventListener("keydown", handleKey);
    return () => window.removeEventListener("keydown", handleKey);
  }, [selectedNode]);

  if (loading) {
    return (
      <div className="flex-1 flex items-center justify-center">
        <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" aria-label="加载中" />
        <span className="sr-only">加载中...</span>
      </div>
    );
  }

  return (
    <div className="flex-1 flex flex-col overflow-hidden">
      {/* Toolbar */}
      <div className="flex items-center gap-2 px-4 py-2 border-b border-border/50 bg-muted/10 shrink-0 flex-wrap">
        <h2 className="text-sm font-medium text-foreground/80 flex items-center gap-2 mr-2">
          <GitBranch className="h-4 w-4 text-primary" />
          知识图谱
        </h2>

        {!graphData ? (
          <Button size="sm" className="rounded-xl gap-1.5 h-8 text-xs" onClick={handleGenerate} disabled={generating}>
            {generating ? <RotateCw className="h-3.5 w-3.5 animate-spin" /> : <Sparkles className="h-3.5 w-3.5" />}
            {generating ? "生成中..." : "一键生成"}
          </Button>
        ) : (
          <Button size="sm" variant="outline" className="rounded-xl gap-1.5 h-8 text-xs" onClick={handleGenerate} disabled={generating}>
            {generating ? <RotateCw className="h-3.5 w-3.5 animate-spin" /> : <Sparkles className="h-3.5 w-3.5" />}
            重新生成
          </Button>
        )}

        <div className="h-4 w-px bg-border/50 mx-1" />

        {/* Search */}
        <div className="relative">
          <Search className="absolute left-2 top-1/2 -translate-y-1/2 h-3 w-3 text-muted-foreground/40" />
          <Input
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="搜索概念..."
            className="h-7 w-36 text-xs pl-7 rounded-lg"
          />
        </div>

        {/* Doc filter */}
        <select
          value={filterDocId ?? ""}
          onChange={(e) => setFilterDocId(e.target.value ? Number(e.target.value) : null)}
          className="h-7 rounded-lg border border-border/50 bg-background px-2 text-[11px] text-muted-foreground"
        >
          <option value="">全部文档</option>
          {docOptions.map((d) => (
            <option key={d.docId} value={d.docId}>{d.fileName ?? d.title}</option>
          ))}
        </select>

        {/* Mobile concept list toggle */}
        {graphData && fgData.nodes.length > 0 && (
          <Button
            size="sm"
            variant={showConceptList ? "default" : "outline"}
            className="md:hidden rounded-xl gap-1.5 h-8 text-xs"
            onClick={() => setShowConceptList((v) => !v)}
          >
            <Search className="h-3.5 w-3.5" />
            {showConceptList ? "关闭列表" : "概念列表"}
          </Button>
        )}

        {/* Legend */}
        <div className="ml-auto flex items-center gap-3 text-[11px] text-muted-foreground/60">
          <span className="flex items-center gap-1"><span className="h-2 w-2 rounded-full" style={{ backgroundColor: getNodeColor(1, isDark) }} /> 1文档</span>
          <span className="flex items-center gap-1"><span className="h-2 w-2 rounded-full" style={{ backgroundColor: getNodeColor(2, isDark) }} /> 2-3文档</span>
          <span className="flex items-center gap-1"><span className="h-2 w-2 rounded-full" style={{ backgroundColor: getNodeColor(4, isDark) }} /> 4+文档</span>
        </div>
      </div>

      {/* Mobile concept list — bypass canvas click issues */}
      {showConceptList && graphData && (
        <div className="md:hidden border-b border-border/50 max-h-[40vh] overflow-y-auto bg-background/95 backdrop-blur shrink-0">
          <div className="p-2 space-y-0.5">
            {fgData.nodes
              .slice()
              .sort((a, b) => b.importance - a.importance)
              .map((n) => (
                <button
                  key={n.id}
                  type="button"
                  onClick={() => { handleNodeClick(n); setShowConceptList(false); }}
                  className="flex items-center gap-2 w-full rounded-lg px-3 py-2 text-xs hover:bg-muted/50 active:bg-muted transition-colors text-left"
                >
                  <span className="h-2 w-2 rounded-full shrink-0" style={{ backgroundColor: n.color }} />
                  <span className="flex-1 truncate text-foreground">{n.name}</span>
                  <span className="text-[11px] text-muted-foreground">{n.docCount} 文档</span>
                </button>
              ))}
          </div>
        </div>
      )}

      {/* Main content: Graph + optional detail panel */}
      <div className="flex-1 flex overflow-hidden">
        {/* Graph area */}
        <div className={cn("flex-1 relative", selectedNode && "md:w-[calc(100%-320px)]")}>
          {!graphData ? (
            <div className="absolute inset-0 flex flex-col items-center justify-center gap-5 text-muted-foreground">
              <div className="flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60">
                <GitBranch className="h-7 w-7 text-muted-foreground/40" />
              </div>
              <div className="text-center space-y-1.5">
                <p className="text-sm font-medium">{loadError ? "加载失败" : "暂无知识图谱"}</p>
                <p className="max-w-sm text-xs leading-6 text-muted-foreground/60">
                  {loadError
                    ? "知识图谱数据加载失败，请检查网络后重试"
                    : "AI 将自动分析所有已上传文档，提取跨文档的核心概念并构建知识网络"}
                </p>
              </div>
              {loadError ? (
                <Button variant="outline" onClick={() => setRetryCount((c) => c + 1)} className="rounded-xl gap-2 h-10">
                  <RotateCw className="h-4 w-4" />
                  重新加载
                </Button>
              ) : (
                <Button onClick={handleGenerate} disabled={generating} className="rounded-xl gap-2 h-10">
                  {generating ? <RotateCw className="h-4 w-4 animate-spin" /> : <Sparkles className="h-4 w-4" />}
                  一键生成知识图谱
                </Button>
              )}
            </div>
          ) : generating ? (
            <div className="absolute inset-0 flex items-center justify-center bg-background/50 backdrop-blur-sm z-10">
              <div className="flex items-center gap-2 text-sm text-muted-foreground">
                <Loader2 className="h-5 w-5 animate-spin" />
                正在分析文档，提取知识概念...
              </div>
            </div>
          ) : (
            <ForceGraph2D
              graphData={fgData}
              nodeLabel="name"
              nodeVal="val"
              nodeColor="color"
              linkColor="color"
              linkWidth={(l: Record<string, unknown>) => (l.strength as number ?? 0.5) * 2}
              onNodeClick={(node: Record<string, unknown>) => handleNodeClick(node as unknown as GraphNode)}
              nodeCanvasObject={(node: Record<string, unknown>, ctx: CanvasRenderingContext2D, globalScale: number) => {
                // Reset label collision rects each animation frame
                const now = performance.now();
                if (now - _lastFrameTime > 50) _labelRects = [];
                _lastFrameTime = now;
                const n = node as unknown as GraphNode;
                const r = n.val * 1.2;
                ctx.fillStyle = n.color;
                ctx.beginPath();
                ctx.arc(n.x!, n.y!, r, 0, 2 * Math.PI);
                ctx.fill();
                // Zoom-aware label filtering: fewer labels when zoomed out
                const minScale = fgData.nodes.length > 30 ? 2.5 : fgData.nodes.length > 15 ? 1.8 : 1.2;
                if (globalScale < minScale) return;
                const fontSize = Math.max(10, Math.min(14, 12 / globalScale * (globalScale * 0.6)));
                ctx.font = `${fontSize}px sans-serif`;
                const label = n.name;
                const labelY = n.y! + r + fontSize;
                const labelW = ctx.measureText(label).width;
                const labelH = fontSize * 1.4;
                const labelX = n.x! - labelW / 2;
                const tp = 2;
                for (const rect of _labelRects) {
                  if (labelX < rect.x + rect.w && labelX + labelW > rect.x &&
                      labelY - tp < rect.y + rect.h && labelY + labelH > rect.y) return;
                }
                _labelRects.push({ x: labelX, y: labelY - tp, w: labelW, h: labelH + tp });
                ctx.fillStyle = isDark ? "rgba(30,25,22,0.8)" : "rgba(255,253,248,0.85)";
                ctx.beginPath();
                ctx.roundRect(labelX - 2, labelY - tp, labelW + 4, labelH + tp, 3);
                ctx.fill();
                ctx.fillStyle = isDark ? "#e8e0d8" : "#2a2218";
                ctx.textAlign = "center";
                ctx.textBaseline = "top";
                ctx.fillText(label, n.x!, labelY);
              }}
              cooldownTicks={100}
              enableZoomInteraction
              enablePanInteraction
            />
          )}
        </div>

        {/* Detail panel — desktop: side panel, mobile: bottom drawer */}
        {selectedNode && (
          <>
            {/* Mobile backdrop */}
            <div className="md:hidden fixed inset-0 z-40 bg-black/30" onClick={() => setSelectedNode(null)} />
            <div
              ref={drawerRef}
              className={cn(
                "flex flex-col border-border bg-card/95 backdrop-blur",
                "max-md:fixed max-md:bottom-0 max-md:left-0 max-md:right-0 max-md:z-50 max-md:max-h-[70vh] max-md:rounded-t-2xl max-md:border-t max-md:shadow-lg",
                "md:w-[320px] md:shrink-0 md:border-l md:bg-card/50",
              )}
              role="dialog"
              aria-modal="true"
              aria-label={`概念详情: ${selectedNode.name}`}
              style={{
                transform: dragOffset > 0 ? `translateY(${dragOffset}px)` : undefined,
                transition: isDragging.current ? "none" : "transform 300ms ease-out",
              }}
            >
            <div
              className="flex items-center justify-between px-4 py-3 border-b border-border/50 shrink-0"
              onTouchStart={(e) => {
                isDragging.current = true;
                dragStartY.current = e.touches[0].clientY;
              }}
              onTouchMove={(e) => {
                if (!isDragging.current) return;
                const delta = e.touches[0].clientY - dragStartY.current;
                const val = Math.max(0, delta);
                dragOffsetRef.current = val;
                setDragOffset(val);
              }}
              onTouchEnd={() => {
                if (!isDragging.current) return;
                isDragging.current = false;
                if (dragOffsetRef.current > 80) {
                  // Animate panel off-screen before unmounting
                  setDragOffset(400);
                  setTimeout(() => {
                    setSelectedNode(null);
                    setDragOffset(0);
                  }, 300);
                } else {
                  setDragOffset(0);
                }
              }}
            >
              {/* Mobile drag indicator */}
              <div className="md:hidden absolute left-1/2 -translate-x-1/2 top-1.5">
                <div className="w-10 h-1 rounded-full bg-muted-foreground/20" />
              </div>
              <h3 className="text-sm font-medium text-foreground truncate">{selectedNode.name}</h3>
              <button type="button" onClick={() => setSelectedNode(null)} className="min-w-[44px] min-h-[44px] flex items-center justify-center rounded-md hover:bg-muted">
                <X className="h-3.5 w-3.5 text-muted-foreground" />
              </button>
            </div>

            <ScrollArea className="flex-1">
              {detailLoading ? (
                <div className="flex items-center justify-center py-12">
                  <Loader2 className="h-4 w-4 animate-spin text-muted-foreground" />
                </div>
              ) : (
                <div className="p-4 space-y-4">
                  {/* Importance */}
                  <div>
                    <div className="flex items-center justify-between mb-1">
                      <span className="text-[11px] text-muted-foreground/60 uppercase tracking-wider">重要度</span>
                      <span className="text-[11px] text-muted-foreground">{selectedNode.importance}/10</span>
                    </div>
                    <div className="h-1.5 rounded-full bg-muted overflow-hidden">
                      <div className="h-full rounded-full bg-primary transition-all"
                        style={{ width: `${(selectedNode.importance / 10) * 100}%` }} />
                    </div>
                  </div>

                  {/* Badges */}
                  <div className="flex gap-1.5 flex-wrap">
                    {selectedNode.documentCount >= 3 && (
                      <Badge className="text-[11px] bg-amber-100 text-amber-800 dark:bg-amber-900/30 dark:text-amber-300">高频考点</Badge>
                    )}
                    <Badge className="text-[11px] bg-muted text-muted-foreground">{selectedNode.documentCount} 个文档</Badge>
                  </div>

                  {/* Definition */}
                  {selectedDetail?.concept.definition && (
                    <div>
                      <span className="text-[11px] text-muted-foreground/60 uppercase tracking-wider">定义</span>
                      <div className="mt-1 text-xs text-muted-foreground leading-relaxed prose prose-sm dark:prose-invert max-w-none">
                        <ReactMarkdown remarkPlugins={[remarkGfm]} rehypePlugins={[rehypeSanitize]}>
                          {selectedDetail.concept.definition}
                        </ReactMarkdown>
                      </div>
                    </div>
                  )}

                  {/* Source documents */}
                  {selectedDocs.length > 0 && (
                    <div>
                      <span className="text-[11px] text-muted-foreground/60 uppercase tracking-wider">
                        出现在 {selectedDocs.length} 个文档中
                      </span>
                      <div className="mt-2 space-y-1">
                        {selectedDocs.map((d) => (
                          <button
                            key={d.docId}
                            type="button"
                            onClick={() => handleDocumentClick(d.sessionId, d.docId)}
                            className="flex items-center gap-2 w-full rounded-lg px-2 py-1.5 text-xs hover:bg-muted/50 transition-colors text-left"
                          >
                            <FileText className="h-3 w-3 shrink-0 text-muted-foreground/50" />
                            <span className="flex-1 truncate text-muted-foreground hover:text-foreground">
                              {d.fileName ?? d.docTitle ?? `文档 #${d.docId}`}
                            </span>
                            <ArrowUpRight className="h-3 w-3 shrink-0 text-muted-foreground/30" />
                          </button>
                        ))}
                      </div>
                    </div>
                  )}

                  {/* Related concepts */}
                  {selectedDetail && selectedDetail.relatedConcepts.length > 0 && (
                    <div>
                      <span className="text-[11px] text-muted-foreground/60 uppercase tracking-wider">关联概念</span>
                      <div className="mt-2 space-y-1">
                        {selectedDetail.relationships.map((r) => {
                          const relatedId = r.sourceId === selectedNode.id ? r.targetId : r.sourceId;
                          const related = selectedDetail.relatedConcepts.find((c) => c.id === relatedId);
                          return (
                            <div key={r.id} className="flex items-center gap-2 text-xs">
                              <span className={cn("text-[11px] px-1 py-0.5 rounded font-medium",
                                r.type === "IS_A" ? "bg-violet-100 text-violet-700 dark:bg-violet-900/30 dark:text-violet-300" :
                                r.type === "PREREQUISITE" ? "bg-rose-100 text-rose-700 dark:bg-rose-900/30 dark:text-rose-300" :
                                "bg-muted text-muted-foreground")}>
                                {RELATION_LABELS[r.type] ?? r.type}
                              </span>
                              <span className="text-muted-foreground truncate">{related?.name ?? `#${relatedId}`}</span>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  )}

                  {/* Ask AI */}
                  <Button
                    variant="outline"
                    size="sm"
                    className="w-full rounded-xl gap-1.5 h-8 text-xs"
                    onClick={() => {
                      const def = selectedDetail?.concept.definition ?? "";
                      onOpenChat(`用户正在查看知识图谱中的概念「${selectedNode.name}」${def ? `: ${def.slice(0, 100)}` : ""}`);
                    }}
                  >
                    <MessageSquare className="h-3 w-3" />
                    Ask AI about this concept
                  </Button>
                </div>
              )}
            </ScrollArea>
            </div>
          </>
        )}
      </div>
    </div>
  );
}
