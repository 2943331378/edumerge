"use client";

import { useState, useEffect } from "react";
import Link from "next/link";
import { cn } from "@/lib/utils";
import { BrandMark } from "@/components/BrandMark";
import { ThemeToggle } from "@/components/theme-toggle";
import {
  FileText, NotebookText, GitFork, Layers, HelpCircle, BookOpen,
  ArrowRight, Sparkles, Shield, Zap, Play, ChevronRight,
  Menu, X, Brain,
} from "lucide-react";

/* ─── 动态打字效果 ─── */
function TypeWriter({ texts, className }: { texts: string[]; className?: string }) {
  const [idx, setIdx] = useState(0);
  const [charIdx, setCharIdx] = useState(0);
  const [del, setDel] = useState(false);

  useEffect(() => {
    const current = texts[idx];
    if (!del && charIdx < current.length) {
      const t = setTimeout(() => setCharIdx((v) => v + 1), 80);
      return () => clearTimeout(t);
    }
    if (!del && charIdx === current.length) {
      const t = setTimeout(() => setDel(true), 2000);
      return () => clearTimeout(t);
    }
    if (del && charIdx > 0) {
      const t = setTimeout(() => setCharIdx((v) => v - 1), 40);
      return () => clearTimeout(t);
    }
    if (del && charIdx === 0) {
      setDel(false);
      setIdx((v) => (v + 1) % texts.length);
    }
  }, [charIdx, del, idx, texts]);

  return (
    <span className={className}>
      {texts[idx].slice(0, charIdx)}
      <span className="animate-pulse text-primary/70">|</span>
    </span>
  );
}

/* ─── 浮动粒子背景 ─── */
function FloatingOrbs() {
  return (
    <div className="absolute inset-0 overflow-hidden pointer-events-none">
      <div className="orb-warm" />
      <div className="orb-earth" />
      <div
        className="absolute inset-0 opacity-[0.03] dark:opacity-[0.05]"
        style={{
          backgroundImage:
            "radial-gradient(circle, currentColor 1px, transparent 1px)",
          backgroundSize: "32px 32px",
        }}
      />
    </div>
  );
}

/* ─── 知识产出物定义 ─── */
const ARTIFACTS = [
  { icon: NotebookText, label: "学习笔记", color: "text-amber-600 dark:text-amber-400", bg: "bg-amber-500/10", border: "border-amber-500/20", delay: 0 },
  { icon: GitFork, label: "思维导图", color: "text-rose-600 dark:text-rose-400", bg: "bg-rose-500/10", border: "border-rose-500/20", delay: 80 },
  { icon: Layers, label: "闪卡记忆", color: "text-teal-600 dark:text-teal-400", bg: "bg-teal-500/10", border: "border-teal-500/20", delay: 160 },
  { icon: HelpCircle, label: "测验巩固", color: "text-violet-600 dark:text-violet-400", bg: "bg-violet-500/10", border: "border-violet-500/20", delay: 240 },
  { icon: BookOpen, label: "学习日志", color: "text-emerald-600 dark:text-emerald-400", bg: "bg-emerald-500/10", border: "border-emerald-500/20", delay: 320 },
  { icon: Brain, label: "知识图谱", color: "text-sky-600 dark:text-sky-400", bg: "bg-sky-500/10", border: "border-sky-500/20", delay: 400 },
];

/* ─── 流程步骤可视化（用于下方的精简版 6 步展示） ─── */
const FLOW_STEPS = [
  { icon: FileText, label: "上传文档", color: "text-primary", bg: "bg-primary/10" },
  { icon: NotebookText, label: "生成笔记", color: "text-amber-700 dark:text-amber-400", bg: "bg-amber-500/10" },
  { icon: GitFork, label: "思维导图", color: "text-rose-600 dark:text-rose-400", bg: "bg-rose-500/10" },
  { icon: Layers, label: "闪卡记忆", color: "text-teal-600 dark:text-teal-400", bg: "bg-teal-500/10" },
  { icon: HelpCircle, label: "测验巩固", color: "text-violet-600 dark:text-violet-400", bg: "bg-violet-500/10" },
  { icon: BookOpen, label: "学习日志", color: "text-emerald-600 dark:text-emerald-400", bg: "bg-emerald-500/10" },
];

/* ─── 特性卡片数据 ─── */
const FEATURES = [
  {
    icon: FileText,
    title: "智能大纲提取",
    desc: "AI 自动识别文档章节结构，勾选指定范围生成内容",
    color: "from-primary to-primary/80",
  },
  {
    icon: NotebookText,
    title: "AI 学习笔记",
    desc: "自动提炼关键概念、公式、案例，生成结构化笔记",
    color: "from-amber-500 to-amber-600",
  },
  {
    icon: GitFork,
    title: "思维导图",
    desc: "可视化知识脉络，支持拖拽交互与 PNG 导出",
    color: "from-rose-500 to-rose-600",
  },
  {
    icon: Layers,
    title: "闪卡记忆",
    desc: "AI 生成正反面闪卡，基于 SM-2 算法间隔重复",
    color: "from-teal-500 to-teal-600",
  },
  {
    icon: HelpCircle,
    title: "测验巩固",
    desc: "自动出题检验掌握程度，错题收录到全局错题本",
    color: "from-violet-500 to-violet-600",
  },
  {
    icon: Sparkles,
    title: "AI 对话助手",
    desc: "基于文档内容的 RAG 问答，回答可追溯到原文",
    color: "from-sky-500 to-sky-600",
  },
];

/* ══════════════════════════════════════════════════════════════
   Landing Page
   ══════════════════════════════════════════════════════════════ */
export default function LandingPage() {
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

  return (
    <div className="relative min-h-screen bg-background text-foreground">
      <FloatingOrbs />

      {/* ════════ Navbar ════════ */}
      <nav className="relative z-10 flex items-center justify-between px-4 sm:px-6 lg:px-8 py-4">
        <BrandMark variant="navbar" />

        {/* Desktop nav */}
        <div className="hidden md:flex items-center gap-3">
          <Link
            href="/demo"
            className="text-sm text-muted-foreground hover:text-foreground transition-colors px-3 py-2"
          >
            体验演示
          </Link>
          <Link
            href="/login"
            className="text-sm text-muted-foreground hover:text-foreground transition-colors px-3 py-2"
          >
            登录
          </Link>
          <Link
            href="/register"
            className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-4 py-2 text-sm font-medium text-primary-foreground shadow-md shadow-primary/20 hover:shadow-lg hover:shadow-primary/30 hover:opacity-90 transition-all"
          >
            免费注册
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
          <ThemeToggle />
        </div>

        {/* Mobile menu button */}
        <div className="flex md:hidden items-center gap-2">
          <ThemeToggle />
          <button
            type="button"
            onClick={() => setMobileMenuOpen((v) => !v)}
            className="p-2 rounded-lg hover:bg-muted transition-colors"
            aria-label={mobileMenuOpen ? "关闭菜单" : "打开菜单"}
          >
            {mobileMenuOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </button>
        </div>
      </nav>

      {/* Mobile full-screen menu */}
      {mobileMenuOpen && (
        <div className="fixed inset-0 z-50 flex flex-col bg-background md:hidden">
          <FloatingOrbs />
          <div className="relative z-10 flex items-center justify-between px-5 py-4">
            <BrandMark variant="navbar" />
            <button
              type="button"
              onClick={() => setMobileMenuOpen(false)}
              className="p-2 rounded-full border border-border/60 hover:bg-muted transition-colors"
              aria-label="关闭菜单"
            >
              <X className="h-5 w-5" />
            </button>
          </div>
          <div className="relative z-10 flex-1 flex flex-col items-center justify-center gap-2 px-8">
            {[
              { href: "/demo", label: "体验演示", icon: Play },
              { href: "/login", label: "登录", icon: null },
            ].map((item) => (
              <Link
                key={item.href}
                href={item.href}
                onClick={() => setMobileMenuOpen(false)}
                className="w-full max-w-xs text-center text-lg font-medium py-3.5 rounded-xl hover:bg-muted/60 transition-colors flex items-center justify-center gap-2"
              >
                {item.icon && <item.icon className="h-4 w-4 text-muted-foreground" />}
                {item.label}
              </Link>
            ))}
            <div className="w-12 h-px bg-border my-4" />
            <Link
              href="/register"
              onClick={() => setMobileMenuOpen(false)}
              className={cn(
                "w-full max-w-xs text-center text-base font-semibold py-3.5 rounded-xl",
                "bg-primary text-primary-foreground shadow-lg shadow-primary/20",
                "hover:shadow-xl hover:shadow-primary/30 active:scale-[0.98] transition-all",
                "flex items-center justify-center gap-2",
              )}
            >
              免费注册
              <ArrowRight className="h-4 w-4" />
            </Link>
          </div>
          <div className="relative z-10 px-5 py-5 text-center text-xs text-muted-foreground/50">
            AI 驱动的智能学习平台
          </div>
        </div>
      )}

      {/* ════════════════════════════════════════════════════════
         Hero Section — 转换管线视觉叙事

         设计方向：不做「徽章 + 标题 + 副标题」的模板化 Hero。
         而是展示产品的核心价值主张的视觉隐喻：
         一份文档 → 经过 AI 加工 → 变成 6 种知识产出物。

         桌面端：水平转换管线
         移动端：垂直堆叠
         ════════════════════════════════════════════════════════ */}
      <section className="relative z-10 flex flex-col items-center px-4 pt-14 sm:pt-24 pb-8 sm:pb-12">
        {/* ── 主标题 ── */}
        <h1 className="text-3xl sm:text-4xl md:text-5xl lg:text-6xl font-bold tracking-tight leading-tight text-center max-w-4xl">
          上传一份材料，
          <br />
          <span className="text-primary">AI 把它变成你的知识体系</span>
        </h1>

        {/* ── 副标题 + typewriter ── */}
        <p className="mt-4 text-sm sm:text-base text-muted-foreground text-center max-w-xl leading-relaxed">
          自动提取大纲 → 生成笔记 → 思维导图 → 闪卡记忆 → 测验巩固 → 智能复习
        </p>
        <p className="mt-2 text-sm text-muted-foreground/60 h-6">
          <TypeWriter
            texts={[
              "试试上传你的课堂笔记……",
              "试试上传你的教材 PDF……",
              "试试上传你的考试大纲……",
              "试试上传你的论文文献……",
            ]}
          />
        </p>

        {/* ── 转换管线视觉 ──
             桌面端：文档 → ◆ → ◆ → ◆ → 知识产出物
             移动端：文档 ↓ 知识产出物 */}
        <div className="mt-10 sm:mt-14 w-full max-w-3xl mx-auto">
          {/* 管线标签 */}
          <div className="flex items-center justify-center gap-4 sm:gap-6 mb-4">
            <span className="text-xs font-medium text-muted-foreground/50 uppercase tracking-widest">
              你的材料
            </span>
            <div className="flex-1 hidden sm:block max-w-[200px]" />
            <span className="text-xs font-medium text-muted-foreground/50 uppercase tracking-widest">
              知识产出
            </span>
          </div>

          {/* 桌面端：水平布局 */}
          <div className="hidden sm:flex items-start justify-center gap-0">
            {/* ── 源文档 ── */}
            <div className="flex flex-col items-center gap-2 shrink-0">
              <div className="relative flex h-16 w-16 items-center justify-center rounded-2xl bg-muted/60 border border-border/60 shadow-sm">
                <FileText className="h-7 w-7 text-muted-foreground/50" />
                {/* 页角折痕 */}
                <div className="absolute -top-px -right-px w-0 h-0 border-t-[14px] border-t-background border-l-[14px] border-l-muted-foreground/15 rounded-tr-2xl" />
              </div>
              <span className="text-[11px] font-medium text-muted-foreground/60">
                PDF / DOCX / PPTX
              </span>
            </div>

            {/* ── 加工管线 ── */}
            <div className="flex items-center pt-[30px] mx-2 sm:mx-3">
              {/* 管线背景轨道 */}
              <div className="relative flex items-center">
                <div className="h-[2px] w-16 sm:w-24 lg:w-32 rounded-full bg-gradient-to-r from-muted-foreground/20 via-primary/30 to-primary/40" />
                {/* 移动的光点 */}
                <div className="absolute top-1/2 -translate-y-1/2 w-2 h-2 rounded-full bg-primary/60 shadow-[0_0_6px] shadow-primary/40 animate-pipeline-particle" />
                <div className="absolute top-1/2 -translate-y-1/2 w-1.5 h-1.5 rounded-full bg-primary/40 shadow-[0_0_4px] shadow-primary/30 animate-pipeline-particle-delayed" />
              </div>

              {/* ◆ 菱形节点 — 呼应 BrandMark 的品牌符号 */}
              <span className="text-[10px] text-primary/30 mx-0.5">◆</span>

              <div className="relative flex items-center">
                <div className="h-[2px] w-12 sm:w-16 lg:w-24 rounded-full bg-gradient-to-r from-primary/40 via-primary/50 to-primary/60" />
                <div className="absolute top-1/2 -translate-y-1/2 w-1.5 h-1.5 rounded-full bg-amber-500/40 shadow-[0_0_4px] shadow-amber-500/20 animate-pipeline-particle-delayed" />
              </div>

              <span className="text-[10px] text-primary/30 mx-0.5">◆</span>

              <div className="flex items-center">
                <div className="h-[2px] w-8 sm:w-10 rounded-full bg-gradient-to-r from-primary/50 to-primary/70" />
                <ArrowRight className="h-3.5 w-3.5 text-primary/50 animate-arrow-pulse -ml-0.5" />
              </div>
            </div>

            {/* ── 知识产出物 — 彩色卡片扇形排列 ── */}
            <div className="grid grid-cols-3 gap-2 shrink-0">
              {ARTIFACTS.map((a, i) => (
                <div
                  key={a.label}
                  className={cn(
                    "flex flex-col items-center gap-1 px-2.5 py-2 rounded-xl border transition-all",
                    a.bg, a.border,
                    "hover:scale-105 hover:shadow-sm cursor-default",
                  )}
                  style={{ animationDelay: `${a.delay}ms` }}
                >
                  <a.icon className={cn("h-4 w-4", a.color)} />
                  <span className="text-[10px] font-medium text-muted-foreground/70 leading-tight text-center">
                    {a.label}
                  </span>
                </div>
              ))}
            </div>
          </div>

          {/* 移动端：垂直布局 */}
          <div className="flex sm:hidden flex-col items-center gap-3">
            {/* 源文档 */}
            <div className="flex flex-col items-center gap-2">
              <div className="relative flex h-14 w-14 items-center justify-center rounded-2xl bg-muted/60 border border-border/60 shadow-sm">
                <FileText className="h-6 w-6 text-muted-foreground/50" />
                <div className="absolute -top-px -right-px w-0 h-0 border-t-[12px] border-t-background border-l-[12px] border-l-muted-foreground/15 rounded-tr-2xl" />
              </div>
              <span className="text-[11px] text-muted-foreground/60">上传你的文档</span>
            </div>

            {/* 垂直箭头 + ◆ */}
            <div className="flex flex-col items-center gap-0.5">
              <span className="text-[10px] text-primary/25">◆</span>
              <div className="w-px h-6 bg-gradient-to-b from-primary/30 to-primary/50" />
              <span className="text-[10px] text-primary/25">◆</span>
              <div className="w-px h-6 bg-gradient-to-b from-primary/40 to-primary/60" />
              <span className="text-[10px] text-primary/25">◆</span>
              <div className="w-px h-4 bg-gradient-to-b from-primary/50 to-primary/70" />
              <ChevronRight className="h-4 w-4 text-primary/50 rotate-90" />
            </div>

            {/* 知识产出物 — 2×3 网格 */}
            <div className="grid grid-cols-3 gap-2 w-full max-w-xs">
              {ARTIFACTS.map((a) => (
                <div
                  key={a.label}
                  className={cn(
                    "flex flex-col items-center gap-1 px-2 py-2.5 rounded-xl border transition-all",
                    a.bg, a.border,
                  )}
                >
                  <a.icon className={cn("h-4 w-4", a.color)} />
                  <span className="text-[10px] font-medium text-muted-foreground/70 leading-tight text-center">
                    {a.label}
                  </span>
                </div>
              ))}
            </div>
          </div>
        </div>

        {/* ── CTAs ── */}
        <div className="mt-10 sm:mt-12 flex flex-col sm:flex-row items-center gap-3">
          <Link
            href="/register"
            className={cn(
              "inline-flex items-center gap-2 rounded-xl px-6 py-3 text-sm font-semibold",
              "bg-primary text-primary-foreground shadow-lg shadow-primary/25",
              "hover:shadow-xl hover:shadow-primary/35 hover:scale-[1.02] active:scale-[0.98]",
              "transition-all duration-200",
            )}
          >
            免费开始使用
            <ArrowRight className="h-4 w-4" />
          </Link>
          <Link
            href="/demo"
            className={cn(
              "inline-flex items-center gap-2 rounded-xl px-6 py-3 text-sm font-medium",
              "border border-border bg-background/50 backdrop-blur",
              "hover:bg-muted hover:border-primary/30",
              "transition-all duration-200",
            )}
          >
            <Play className="h-4 w-4" />
            先看看效果
          </Link>
        </div>
      </section>

      {/* ════════ 6-Step Flow Visual ════════ */}
      <section className="relative z-10 px-4 pb-16 sm:pb-24">
        <div className="max-w-4xl mx-auto">
          <div className="text-center mb-8">
            <p className="text-xs font-medium text-muted-foreground/50 uppercase tracking-widest mb-2">
              学习路径
            </p>
            <h2 className="text-xl sm:text-2xl font-bold tracking-tight">
              一份材料，<span className="text-primary">六步吃透</span>
            </h2>
          </div>
          <div className="flex flex-wrap items-center justify-center gap-2 sm:gap-0">
            {FLOW_STEPS.map((step, i) => (
              <div key={step.label} className="flex items-center">
                <div className={cn(
                  "flex flex-col items-center gap-1.5 px-3 py-2 rounded-xl",
                  "hover:bg-muted/50 transition-all group cursor-default",
                )}>
                  <div className={cn(
                    "flex h-10 w-10 sm:h-12 sm:w-12 items-center justify-center rounded-xl border transition-all",
                    step.bg, "border-current/10",
                    "group-hover:scale-110 group-hover:shadow-lg",
                  )}>
                    <step.icon className={cn("h-5 w-5 sm:h-6 sm:w-6", step.color)} />
                  </div>
                  <span className="text-xs font-medium text-muted-foreground group-hover:text-foreground transition-colors">
                    {step.label}
                  </span>
                </div>
                {i < FLOW_STEPS.length - 1 && (
                  <ChevronRight className="h-4 w-4 text-muted-foreground/25 hidden sm:block mx-1" />
                )}
              </div>
            ))}
          </div>
        </div>
      </section>

      {/* ════════ Features Grid ════════ */}
      <section className="relative z-10 px-4 pb-16 sm:pb-24">
        <div className="max-w-5xl mx-auto">
          <div className="text-center mb-10 sm:mb-14">
            <p className="text-xs font-medium text-muted-foreground/50 uppercase tracking-widest mb-2">
              核心功能
            </p>
            <h2 className="text-2xl sm:text-3xl font-bold tracking-tight">
              不只是阅读，<span className="text-primary">是深度学习</span>
            </h2>
            <p className="mt-3 text-sm sm:text-base text-muted-foreground max-w-xl mx-auto">
              AI 帮你把任何学习材料拆解、重组、内化，形成完整的知识网络
            </p>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4 sm:gap-5">
            {FEATURES.map((f) => (
              <div
                key={f.title}
                className={cn(
                  "group relative rounded-2xl border border-border/50 bg-card/50 backdrop-blur p-5 sm:p-6",
                  "hover:border-primary/30 hover:shadow-lg hover:shadow-primary/5",
                  "transition-all duration-300",
                )}
              >
                <div className={cn(
                  "inline-flex h-10 w-10 items-center justify-center rounded-xl mb-4",
                  "bg-gradient-to-br text-white shadow-md",
                  f.color,
                )}>
                  <f.icon className="h-5 w-5" />
                </div>
                <h3 className="text-[15px] font-semibold mb-1.5">{f.title}</h3>
                <p className="text-[13px] leading-relaxed text-muted-foreground">{f.desc}</p>
              </div>
            ))}
          </div>
        </div>
      </section>

      {/* ════════ Trust Section ════════ */}
      <section className="relative z-10 px-4 pb-16 sm:pb-24">
        <div className="max-w-3xl mx-auto">
          <div className="rounded-2xl border border-border/50 bg-card/30 backdrop-blur p-6 sm:p-8">
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-6 sm:gap-8">
              {[
                { icon: FileText, title: "回答可溯源", desc: "基于 RAG 检索增强，每个回答都能追溯到原文出处" },
                { icon: Shield, title: "文档安全", desc: "你的文档仅用于生成学习资料，不会被分享给第三方" },
                { icon: Zap, title: "多格式支持", desc: "支持 PDF、DOCX、PPTX、TXT、Markdown、HTML、Excel、CSV" },
              ].map((t) => (
                <div key={t.title} className="flex flex-col items-center text-center gap-2">
                  <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-primary/10">
                    <t.icon className="h-4 w-4 text-primary" />
                  </div>
                  <h4 className="text-[13px] font-semibold">{t.title}</h4>
                  <p className="text-xs text-muted-foreground leading-relaxed">{t.desc}</p>
                </div>
              ))}
            </div>
          </div>
        </div>
      </section>

      {/* ════════ CTA Section ════════ */}
      <section className="relative z-10 px-4 pb-16 sm:pb-24">
        <div className="max-w-2xl mx-auto text-center">
          <h2 className="text-2xl sm:text-3xl font-bold tracking-tight">
            准备好了吗？
          </h2>
          <p className="mt-3 text-muted-foreground">
            上传你的第一份学习材料，让 AI 帮你高效学习
          </p>
          <div className="mt-6 flex flex-col sm:flex-row items-center justify-center gap-3">
            <Link
              href="/register"
              className="inline-flex items-center gap-2 rounded-xl bg-primary px-6 py-3 text-sm font-semibold text-primary-foreground shadow-lg shadow-primary/25 hover:shadow-xl hover:shadow-primary/35 transition-all"
            >
              立即免费注册
              <ArrowRight className="h-4 w-4" />
            </Link>
            <Link
              href="/demo"
              className="inline-flex items-center gap-2 text-sm text-muted-foreground hover:text-foreground transition-colors"
            >
              <Play className="h-4 w-4" />
              先体验演示
            </Link>
          </div>
        </div>
      </section>

      {/* ════════ Footer ════════ */}
      <footer className="relative z-10 border-t border-border/50 px-4 py-6">
        <div className="max-w-5xl mx-auto flex flex-col sm:flex-row items-center justify-between gap-3 text-xs text-muted-foreground">
          <div className="flex items-center gap-2">
            <BrandMark variant="compact" />
            <span className="text-muted-foreground/60">· © 2026 AI 学习伴侣</span>
          </div>
          <div className="flex items-center gap-4">
            <Link href="/login" className="hover:text-foreground transition-colors">登录</Link>
            <Link href="/register" className="hover:text-foreground transition-colors">注册</Link>
            <Link href="/demo" className="hover:text-foreground transition-colors">演示</Link>
          </div>
        </div>
      </footer>
    </div>
  );
}
