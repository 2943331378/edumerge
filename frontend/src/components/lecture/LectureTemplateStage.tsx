"use client";

import type { CSSProperties } from "react";
import {
  AlertTriangle,
  ArrowRight,
  BookOpen,
  CheckCircle2,
  Lightbulb,
  ListChecks,
  Quote,
  Sparkles,
  Target,
} from "lucide-react";
import type { LectureScene, LectureVisual } from "@/lib/lecture";

interface StageProps {
  scene: LectureScene;
  visualStep: number;
}

const ROLE_LABEL: Record<string, string> = {
  hook: "开场",
  concept: "概念",
  mechanism: "机制",
  example: "示例",
  pitfall: "易错",
  recap: "小结",
};

const ROLE_ICON: Record<string, typeof Target> = {
  hook: Sparkles,
  concept: BookOpen,
  mechanism: ListChecks,
  example: Lightbulb,
  pitfall: AlertTriangle,
  recap: Target,
};

function fadeStyle(visible: boolean, delay = 0): CSSProperties {
  return {
    opacity: visible ? 1 : 0,
    transform: visible ? "translateY(0)" : "translateY(14px)",
    transition:
      "opacity 350ms cubic-bezier(0.23, 1, 0.32, 1), transform 350ms cubic-bezier(0.23, 1, 0.32, 1)",
    transitionDelay: `${Math.max(0, delay)}ms`,
  };
}

export function LectureTemplateStage({ scene, visualStep }: StageProps) {
  const visual: LectureVisual = scene.visual ?? {};
  const roleIcon = ROLE_ICON[scene.role] ?? Sparkles;
  const RoleIcon = roleIcon;
  const visible = (step: number) => visualStep >= step;

  return (
    <div className="relative flex h-full min-h-0 w-full flex-col overflow-hidden bg-[var(--surface-paper)] p-4 text-foreground dark:bg-[var(--background)] md:p-6">
      <header className="flex shrink-0 items-start justify-between gap-4 border-b border-border/30 pb-4">
        <div className="flex min-w-0 items-start gap-3">
          <RoleIcon className="mt-0.5 h-4 w-4 shrink-0 text-primary/70" />
          <div className="min-w-0">
          <div className="flex items-center gap-2 text-[11px] font-medium uppercase tracking-[0.18em] text-primary/70">
            <span>{ROLE_LABEL[scene.role] ?? "讲解"}</span>
            <span className="text-muted-foreground/30">·</span>
            <span>第 {scene.sceneNo} 讲</span>
          </div>
          <h2 className="mt-1 truncate font-brand-heading text-xl font-bold leading-tight md:text-2xl">
            {scene.title}
          </h2>
          </div>
        </div>
        <span className="shrink-0 text-[11px] tabular-nums text-muted-foreground">
          约 {Math.max(1, Math.round((scene.durationSec ?? 45) / 10)) * 10}s
        </span>
      </header>

      <div className="mt-4 min-h-0 flex-1 overflow-auto">
        {renderTemplate(scene.template, visual, visible, visualStep)}
      </div>
    </div>
  );
}

function renderTemplate(
  template: string,
  visual: LectureVisual,
  visible: (step: number) => boolean,
  visualStep: number,
) {
  const headline = visual.headline ?? visual.question ?? "核心内容";
  const subtitle = visual.subtitle ?? visual.answer ?? "";
  const bullets = visual.bullets ?? [];
  const steps = visual.steps ?? [];
  const left = visual.left ?? [];
  const right = visual.right ?? [];
  const columns = visual.columns ?? [];
  const takeaways = visual.takeaways ?? [];

  if (template === "hook") {
    return (
      <div className="flex h-full flex-col justify-center gap-5 text-center">
        <div style={fadeStyle(visible(1))} className="mx-auto flex h-16 w-16 items-center justify-center rounded-2xl bg-amber-500/10 text-amber-600 dark:text-amber-400">
          <Sparkles className="h-8 w-8" />
        </div>
        <div style={fadeStyle(visible(1), 80)}>
          <p className="text-xs font-medium uppercase tracking-[0.22em] text-muted-foreground">先想一个问题</p>
          <h3 className="mx-auto mt-3 max-w-3xl text-balance font-brand-heading text-2xl font-bold leading-tight md:text-4xl">
            {headline}
          </h3>
          {subtitle && (
            <p className="mx-auto mt-4 max-w-2xl text-sm leading-relaxed text-muted-foreground md:text-base">
              {subtitle}
            </p>
          )}
        </div>
        {bullets.length > 0 && (
          <div className="mx-auto grid w-full max-w-3xl gap-3 md:grid-cols-3">
            {bullets.map((text, i) => {
              const revealed = visible(i + 2);
              const isCurrent = visualStep === i + 2;
              return (
                <div
                  key={i}
                  style={fadeStyle(revealed, i * 100)}
                  className={`rounded-xl border p-3 text-sm leading-relaxed transition-colors duration-200 ${
                    isCurrent
                      ? "border-primary/30 bg-primary/5"
                      : "border-border/40 bg-background/60"
                  }`}
                >
                  <span className={`mb-2 flex h-6 w-6 items-center justify-center rounded-md text-[11px] font-bold transition-colors duration-200 ${
                    isCurrent ? "bg-primary/10 text-primary" : "bg-muted text-muted-foreground"
                  }`}>
                    {i + 1}
                  </span>
                  {text}
                </div>
              );
            })}
          </div>
        )}
      </div>
    );
  }

  if (template === "flow") {
    return (
      <div className="flex h-full flex-col gap-4">
        <div style={fadeStyle(visible(1))}>
          <p className="text-sm font-semibold text-foreground/80">{headline}</p>
          {subtitle && <p className="mt-1 text-xs text-muted-foreground">{subtitle}</p>}
        </div>
        <div className="grid flex-1 content-start gap-3">
          {steps.map((step, i) => {
            const revealed = visible(i + 2);
            const isCurrent = visualStep === i + 2;
            return (
              <div
                key={i}
                style={fadeStyle(revealed, i * 90)}
                className={`flex items-center gap-3 rounded-xl border p-3 transition-colors duration-200 ${
                  revealed
                    ? isCurrent
                      ? "border-primary/30 bg-primary/5"
                      : "border-border/40 bg-background/40"
                    : "border-border/30 bg-background/20"
                }`}
              >
                <span className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-lg font-brand-heading text-sm font-bold transition-colors duration-200 ${
                  isCurrent ? "bg-primary/10 text-primary" : "bg-muted text-muted-foreground"
                }`}>
                  {i + 1}
                </span>
                <span className="min-w-0 flex-1 text-sm leading-relaxed">{step}</span>
                {i < steps.length - 1 && <ArrowRight className="h-4 w-4 shrink-0 text-muted-foreground/30" />}
              </div>
            );
          })}
        </div>
      </div>
    );
  }

  if (template === "compare") {
    return (
      <div className="flex h-full flex-col gap-4">
        <div style={fadeStyle(visible(1))}>
          <p className="text-sm font-semibold text-foreground/80">{headline}</p>
          {subtitle && <p className="mt-1 text-xs text-muted-foreground">{subtitle}</p>}
        </div>
        {columns.length > 1 ? (
          <div className="min-h-0 flex-1 overflow-x-auto rounded-xl border border-border/40">
            <table className="w-full text-left text-sm">
              <tbody>
                {columns.map((row, r) => {
                  const rowStep = r === 0 ? 1 : r + 1;
                  const isCurrent = r > 0 && visualStep === rowStep;
                  return (
                    <tr
                      key={r}
                      style={fadeStyle(visible(rowStep), r > 0 ? (r - 1) * 90 : 0)}
                      className={`${r === 0 ? "bg-muted/50 font-semibold" : "border-t border-border/30"} ${
                        isCurrent ? "bg-primary/5" : ""
                      }`}
                    >
                      {row.map((cell, c) => (
                        <td key={c} className="min-w-28 px-3 py-2 align-top">{cell}</td>
                      ))}
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        ) : (
          <div className="grid min-h-0 flex-1 content-start gap-3">
            {Array.from({ length: Math.max(left.length, right.length) }, (_, i) => {
              const isCurrent = visualStep === i + 2;
              return (
                <div
                  key={i}
                  style={fadeStyle(visible(i + 2), i * 90)}
                  className={`grid gap-3 rounded-xl border p-3 transition-colors duration-200 md:grid-cols-2 ${
                    isCurrent ? "border-primary/30 bg-primary/5" : "border-border/40 bg-background/40"
                  }`}
                >
                  <p className="text-sm text-destructive dark:text-red-400">{left[i] ?? "常见理解"}</p>
                  <p className="text-sm text-emerald-600 dark:text-emerald-500">{right[i] ?? "准确理解"}</p>
                </div>
              );
            })}
          </div>
        )}
      </div>
    );
  }

  if (template === "example") {
    return (
      <div className="flex h-full flex-col gap-4">
        <div style={fadeStyle(visible(1))} className="rounded-xl border border-amber-500/20 bg-amber-500/5 p-4">
          <p className="text-xs font-semibold uppercase tracking-wider text-amber-600 dark:text-amber-400">问题</p>
          <h3 className="mt-1 text-base font-semibold leading-snug md:text-lg">{visual.question ?? headline}</h3>
        </div>
        <div className="grid min-h-0 flex-1 gap-3 md:grid-cols-2">
          <div className="space-y-2">
            {steps.map((step, i) => {
              const isCurrent = visualStep === i + 2;
              return (
                <div
                  key={i}
                  style={fadeStyle(visible(i + 2), i * 90)}
                  className={`flex items-start gap-2 rounded-lg border p-2.5 text-sm transition-colors duration-200 ${
                    isCurrent ? "border-amber-500/30 bg-amber-500/5" : "border-border/40 bg-background/40"
                  }`}
                >
                  <span className={`mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-md text-[11px] font-bold transition-colors duration-200 ${
                    isCurrent
                      ? "bg-amber-500/10 text-amber-600 dark:text-amber-400"
                      : "bg-muted text-muted-foreground"
                  }`}>
                    {i + 1}
                  </span>
                  <span className="leading-relaxed">{step}</span>
                </div>
              );
            })}
          </div>
          <div style={fadeStyle(visible(steps.length + 2), 160)} className="rounded-xl border border-emerald-500/20 bg-emerald-500/5 p-4">
            <div className="flex items-center gap-2 text-xs font-semibold text-emerald-600 dark:text-emerald-500">
              <CheckCircle2 className="h-4 w-4" /> 结论
            </div>
            <p className="mt-3 text-sm leading-relaxed">{visual.answer ?? subtitle}</p>
          </div>
        </div>
      </div>
    );
  }

  if (template === "pitfall") {
    return (
      <div className="flex h-full flex-col gap-4">
        <div style={fadeStyle(visible(1))}>
          <p className="text-sm font-semibold text-foreground/80">{headline}</p>
          {subtitle && <p className="mt-1 text-xs text-muted-foreground">{subtitle}</p>}
        </div>
        <div className="grid min-h-0 flex-1 gap-3 md:grid-cols-2">
          <div style={fadeStyle(visible(1))} className="rounded-xl border border-amber-500/20 bg-background/50 p-4">
            <div className="flex items-center gap-2 text-xs font-semibold text-amber-600 dark:text-amber-400">
              <AlertTriangle className="h-4 w-4" /> 容易错
            </div>
            <ul className="mt-3 space-y-2">
              {left.map((text, i) => (
                <li key={i} style={fadeStyle(visible(i + 2), i * 80)} className="text-sm leading-relaxed text-muted-foreground">{text}</li>
              ))}
            </ul>
          </div>
          <div style={fadeStyle(visible(2), 120)} className="rounded-xl border border-emerald-500/20 bg-background/50 p-4">
            <div className="flex items-center gap-2 text-xs font-semibold text-emerald-600 dark:text-emerald-500">
              <CheckCircle2 className="h-4 w-4" /> 正确做法
            </div>
            <ul className="mt-3 space-y-2">
              {right.map((text, i) => (
                <li key={i} style={fadeStyle(visible(i + 2), i * 80)} className="text-sm leading-relaxed">{text}</li>
              ))}
            </ul>
          </div>
        </div>
      </div>
    );
  }

  if (template === "recap") {
    return (
      <div className="flex h-full flex-col justify-center gap-5">
        <div style={fadeStyle(visible(1))}>
          <p className="text-xs font-semibold uppercase tracking-[0.2em] text-primary/70">记住这三件事</p>
          <h3 className="mt-2 text-xl font-bold md:text-2xl">{headline}</h3>
        </div>
        <div className="grid gap-3 md:grid-cols-3">
          {takeaways.map((text, i) => {
            const isCurrent = visualStep === i + 2;
            return (
              <div
                key={i}
                style={fadeStyle(visible(i + 2), i * 120)}
                className={`rounded-xl border p-4 transition-colors duration-200 ${
                  isCurrent ? "border-primary/30 bg-primary/5" : "border-border/40 bg-background/60"
                }`}
              >
                <div className={`flex h-7 w-7 items-center justify-center rounded-lg text-sm font-bold transition-colors duration-200 ${
                  isCurrent ? "bg-primary/10 text-primary" : "bg-muted text-muted-foreground"
                }`}>
                  {i + 1}
                </div>
                <p className="mt-3 text-sm leading-relaxed">{text}</p>
              </div>
            );
          })}
        </div>
        {subtitle && (
          <div style={fadeStyle(visible(4), 220)} className="flex items-start gap-2 rounded-xl border border-amber-500/20 bg-amber-500/5 p-3 text-sm text-muted-foreground">
            <Quote className="mt-0.5 h-4 w-4 shrink-0 text-amber-500" />
            <span>{subtitle}</span>
          </div>
        )}
      </div>
    );
  }

  // concept 与默认模板
  return (
    <div className="flex h-full flex-col gap-5">
      <div style={fadeStyle(visible(1))}>
        <p className="text-xs font-semibold uppercase tracking-[0.18em] text-primary/70">核心概念</p>
        <h3 className="mt-2 text-xl font-bold md:text-2xl">{headline}</h3>
        {subtitle && <p className="mt-3 max-w-3xl text-sm leading-relaxed text-muted-foreground md:text-base">{subtitle}</p>}
      </div>
      <div className="grid min-h-0 flex-1 content-start gap-3 md:grid-cols-2">
        {bullets.map((text, i) => {
          const isCurrent = visualStep === i + 2;
          return (
            <div
              key={i}
              style={fadeStyle(visible(i + 2), i * 100)}
              className={`flex items-start gap-2.5 rounded-xl border p-3.5 text-sm leading-relaxed transition-colors duration-200 ${
                isCurrent ? "border-primary/30 bg-primary/5" : "border-border/40 bg-background/60"
              }`}
            >
              <span className={`mt-0.5 flex h-5 w-5 shrink-0 items-center justify-center rounded-md text-[11px] font-bold transition-colors duration-200 ${
                isCurrent ? "bg-primary/10 text-primary" : "bg-muted text-muted-foreground"
              }`}>
                {i + 1}
              </span>
              <span>{text}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}
