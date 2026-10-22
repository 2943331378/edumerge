"use client";

import { useState, useEffect } from "react";
import Link from "next/link";
import { cn } from "@/lib/utils";
import { BrandMark } from "@/components/BrandMark";
import { ThemeToggle } from "@/components/theme-toggle";
import {
  FileText, NotebookText, GitFork, Layers, HelpCircle, BookOpen,
  ArrowRight, Shield, Zap, Play, ChevronRight,
  Menu, X, Brain, LogIn, Tag,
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
  { icon: NotebookText, label: "学习笔记", color: "text-primary", bg: "bg-primary/10", border: "border-primary/20", delay: 0 },
  { icon: GitFork, label: "思维导图", color: "text-primary", bg: "bg-primary/10", border: "border-primary/20", delay: 80 },
  { icon: Layers, label: "闪卡记忆", color: "text-amber-600 dark:text-amber-400", bg: "bg-amber-500/10", border: "border-amber-500/20", delay: 160 },
  { icon: HelpCircle, label: "测验巩固", color: "text-amber-600 dark:text-amber-400", bg: "bg-amber-500/10", border: "border-amber-500/20", delay: 240 },
  { icon: BookOpen, label: "学习日志", color: "text-teal-600 dark:text-teal-400", bg: "bg-teal-500/10", border: "border-teal-500/20", delay: 320 },
  { icon: Brain, label: "知识图谱", color: "text-teal-600 dark:text-teal-400", bg: "bg-teal-500/10", border: "border-teal-500/20", delay: 400 },
];

/* ─── 已移除未使用的 FLOW_STEPS / FEATURES 常量（保留上方 ARTIFACTS） ─── */

/* ══════════════════════════════════════════════════════════════
   Landing Page
   ══════════════════════════════════════════════════════════════ */
export default function LandingPage() {
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

  // 移动全屏菜单：打开时锁 body 滚动（防背景穿透）+ Esc 关闭
  useEffect(() => {
    if (!mobileMenuOpen) return;
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        setMobileMenuOpen(false);
      }
    };
    document.addEventListener("keydown", onKey);
    return () => {
      document.body.style.overflow = prevOverflow;
      document.removeEventListener("keydown", onKey);
    };
  }, [mobileMenuOpen]);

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
          {/* 价格页是公开的，访客在注册前就该能看——否则只有已登录用户才知道有套餐 */}
          <Link
            href="/pricing"
            className="text-sm text-muted-foreground hover:text-foreground transition-colors px-3 py-2"
          >
            价格
          </Link>
          {/* 登录/注册 — 同高按钮对（描边 + 实心），视觉平衡 */}
          <Link
            href="/login"
            className="inline-flex h-9 items-center justify-center rounded-xl border border-border/70 px-4 text-sm font-medium text-foreground hover:border-primary/40 hover:bg-muted transition-all duration-200"
          >
            登录
          </Link>
          <Link
            href="/register"
            className="inline-flex h-9 items-center justify-center rounded-xl bg-primary px-4 text-sm font-medium text-primary-foreground shadow-sm shadow-primary/20 hover:shadow hover:shadow-primary/30 hover:opacity-90 transition-all duration-200"
          >
            免费注册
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
        <div className="fixed inset-0 z-50 flex flex-col bg-background md:hidden animate-in fade-in duration-200">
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
              { href: "/pricing", label: "价格", icon: Tag },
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
            {/* 登录/注册 — 同高按钮对 */}
            <Link
              href="/login"
              onClick={() => setMobileMenuOpen(false)}
              className={cn(
                "w-full max-w-xs text-center text-base font-medium py-3.5 rounded-xl",
                "border border-border/70 text-foreground",
                "hover:bg-muted/60 hover:border-primary/40 transition-all",
                "flex items-center justify-center gap-2",
              )}
            >
              <LogIn className="h-4 w-4 text-muted-foreground" />
              登录
            </Link>
            <Link
              href="/register"
              onClick={() => setMobileMenuOpen(false)}
              className={cn(
                "w-full max-w-xs text-center text-base font-semibold py-3.5 rounded-xl",
                "bg-primary text-primary-foreground shadow-lg shadow-primary/20",
                "hover:shadow-lg hover:shadow-primary/30 active:scale-[0.98] transition-all",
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
        <h1 className="font-brand-heading text-3xl sm:text-4xl md:text-5xl lg:text-6xl font-bold tracking-tight leading-tight text-center max-w-4xl">
          上传一份材料，
          <br />
          <span className="text-primary">AI 把它变成你的知识体系</span>
        </h1>

        {/* ── 副标题 + typewriter ── */}
        <p className="mt-4 text-sm sm:text-base text-muted-foreground text-center max-w-xl leading-relaxed">
          三步学好一份材料：<span className="text-primary font-medium">读懂</span> · <span className="text-amber-600 dark:text-amber-400 font-medium">记住</span> · <span className="text-teal-600 dark:text-teal-400 font-medium">沉淀</span>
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
              <span className="text-[11px] text-primary/30 mx-0.5">◆</span>

              <div className="relative flex items-center">
                <div className="h-[2px] w-12 sm:w-16 lg:w-24 rounded-full bg-gradient-to-r from-primary/40 via-primary/50 to-primary/60" />
                <div className="absolute top-1/2 -translate-y-1/2 w-1.5 h-1.5 rounded-full bg-amber-500/40 shadow-[0_0_4px] shadow-amber-500/20 animate-pipeline-particle-delayed" />
              </div>

              <span className="text-[11px] text-primary/30 mx-0.5">◆</span>

              <div className="flex items-center">
                <div className="h-[2px] w-8 sm:w-10 rounded-full bg-gradient-to-r from-primary/50 to-primary/70" />
                <ArrowRight className="h-3.5 w-3.5 text-primary/50 animate-arrow-pulse -ml-0.5" />
              </div>
            </div>

            {/* ── 知识产出物 — 彩色卡片扇形排列 ── */}
            <div className="grid grid-cols-3 gap-2 shrink-0">
              {ARTIFACTS.map((a) => (
                <div
                  key={a.label}
                  className={cn(
                    "flex flex-col items-center gap-1 px-2.5 py-2 rounded-xl border transition-all",
                    a.bg, a.border,
                    "hover:shadow-sm cursor-default",
                  )}
                  style={{ animationDelay: `${a.delay}ms` }}
                >
                  <a.icon className={cn("h-4 w-4", a.color)} />
                  <span className="text-[11px] font-medium text-muted-foreground/70 leading-tight text-center">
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
              <span className="text-[11px] text-primary/25">◆</span>
              <div className="w-px h-6 bg-gradient-to-b from-primary/30 to-primary/50" />
              <span className="text-[11px] text-primary/25">◆</span>
              <div className="w-px h-6 bg-gradient-to-b from-primary/40 to-primary/60" />
              <span className="text-[11px] text-primary/25">◆</span>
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
                  <span className="text-[11px] font-medium text-muted-foreground/70 leading-tight text-center">
                    {a.label}
                  </span>
                </div>
              ))}
            </div>
          </div>
        </div>

        {/* ── CTAs — 注册（主）+ 登录（描边）+ 演示（文字） ── */}
        <div className="mt-10 sm:mt-12 flex flex-col sm:flex-row items-center gap-3">
          <Link
            href="/register"
            className={cn(
              "inline-flex items-center gap-2 rounded-xl px-6 py-3 text-sm font-semibold",
              "bg-primary text-primary-foreground shadow-lg shadow-primary/25",
              "hover:shadow-lg hover:shadow-primary/35 active:scale-[0.98]",
              "transition-all duration-200",
            )}
          >
            免费开始使用
            <ArrowRight className="h-4 w-4" />
          </Link>
          <Link
            href="/login"
            className={cn(
              "inline-flex items-center gap-2 rounded-xl px-6 py-3 text-sm font-medium",
              "border border-border bg-background/50 backdrop-blur",
              "hover:bg-muted hover:border-primary/30",
              "transition-all duration-200",
            )}
          >
            <LogIn className="h-4 w-4" />
            登录
          </Link>
          <Link
            href="/demo"
            className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-primary transition-colors"
          >
            <Play className="h-4 w-4" />
            先体验演示
          </Link>
        </div>
      </section>

      {/* ════════ 三步学习法 ════════ */}
      <section className="relative z-10 px-4 pb-16 sm:pb-24">
        <div className="max-w-4xl mx-auto">
          <div className="text-center mb-10">
            <p className="text-xs font-medium text-muted-foreground/50 uppercase tracking-widest mb-2">
              学习路径
            </p>
            <h2 className="text-2xl sm:text-3xl font-bold tracking-tight">
              三步学好一份材料
            </h2>
            <p className="mt-2 text-sm text-muted-foreground max-w-lg mx-auto">
              不再被工具列表淹没 — 每一步都有清晰的目标和产出
            </p>
          </div>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
            {[
              {
                phase: "读懂",
                accent: "text-primary",
                bg: "bg-primary/5",
                border: "border-primary/20",
                desc: "理解文档内容",
                steps: [
                  { icon: FileText, label: "文档大纲", desc: "AI 提取章节结构" },
                  { icon: NotebookText, label: "生成笔记", desc: "结构化学习笔记" },
                  { icon: GitFork, label: "思维导图", desc: "可视化知识脉络" },
                ],
              },
              {
                phase: "记住",
                accent: "text-amber-600 dark:text-amber-400",
                bg: "bg-amber-500/5",
                border: "border-amber-500/20",
                desc: "把重点记牢",
                steps: [
                  { icon: Layers, label: "闪卡记忆", desc: "SM-2 间隔重复" },
                  { icon: HelpCircle, label: "测验巩固", desc: "自动出题 + 错题本" },
                ],
              },
              {
                phase: "沉淀",
                accent: "text-teal-600 dark:text-teal-400",
                bg: "bg-teal-500/5",
                border: "border-teal-500/20",
                desc: "形成自己的体系",
                steps: [
                  { icon: BookOpen, label: "学习日志", desc: "AI 自动提取要点" },
                  { icon: Brain, label: "知识图谱", desc: "跨文档概念关联" },
                ],
              },
            ].map((phase) => (
              <div
                key={phase.phase}
                className={cn(
                  "rounded-2xl border p-5",
                  phase.bg, phase.border,
                  "transition-all duration-300 hover:shadow-md",
                )}
              >
                <div className="flex items-center gap-2 mb-4">
                  <span className={cn("text-lg font-bold font-brand-heading", phase.accent)}>
                    {phase.phase}
                  </span>
                  <span className="text-xs text-muted-foreground">{phase.desc}</span>
                </div>
                <div className="space-y-2.5">
                  {phase.steps.map((step) => (
                    <div key={step.label} className="flex items-center gap-3">
                      <div className={cn(
                        "flex h-8 w-8 shrink-0 items-center justify-center rounded-lg",
                        phase.bg, "border", phase.border,
                      )}>
                        <step.icon className={cn("h-3.5 w-3.5", phase.accent)} />
                      </div>
                      <div className="min-w-0">
                        <p className="text-sm font-medium text-foreground">{step.label}</p>
                        <p className="text-xs text-muted-foreground">{step.desc}</p>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            ))}
          </div>
        </div>
      </section>

      {/* ════════ 核心理念 ════════ */}
      <section className="relative z-10 px-4 pb-16 sm:pb-24">
        <div className="max-w-5xl mx-auto">
          <div className="text-center mb-10 sm:mb-14">
            <p className="text-xs font-medium text-muted-foreground/50 uppercase tracking-widest mb-2">
              核心理念
            </p>
            <h2 className="text-2xl sm:text-3xl font-bold tracking-tight">
              让 AI 帮你<span className="text-primary">真正学会</span>
            </h2>
            <p className="mt-3 text-sm sm:text-base text-muted-foreground max-w-xl mx-auto">
              从读懂到记住再到沉淀 — 不是表面的工具堆砌，而是有目标的深度学习闭环
            </p>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-3 gap-5">
            {[
              {
                title: "文档 → 知识",
                desc: "上传一份材料，AI 自动解析结构、提取关键概念、生成笔记和思维导图。不再被动阅读，主动理解和组织。",
                accent: "text-primary",
              },
              {
                title: "记忆 → 巩固",
                desc: "AI 生成闪卡和测验题，SM-2 算法精准安排每次复习。错题自动收录，薄弱点一目了然。学不好才怪。",
                accent: "text-amber-600 dark:text-amber-400",
              },
              {
                title: "碎片 → 体系",
                desc: "学习日志记录每一份洞察，知识图谱串联跨文档概念。你的知识体系，随时间自然增长。",
                accent: "text-teal-600 dark:text-teal-400",
              },
            ].map((item) => (
              <div
                key={item.title}
                className={cn(
                  "group relative rounded-2xl border border-border/50 bg-card/50 backdrop-blur p-6",
                  "hover:border-primary/20 hover:shadow-md transition-all duration-300",
                )}
              >
                <h3 className={cn("text-lg font-brand-heading mb-3", item.accent)}>
                  {item.title}
                </h3>
                <p className="text-sm leading-relaxed text-muted-foreground">{item.desc}</p>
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
              className="inline-flex items-center gap-2 rounded-xl bg-primary px-6 py-3 text-sm font-semibold text-primary-foreground shadow-lg shadow-primary/25 hover:shadow-lg hover:shadow-primary/35 transition-all"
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
