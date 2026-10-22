"use client";

import { Select } from "@/components/ui/select";

import { useCallback, useEffect, useMemo, useState } from "react";
import { cn } from "@/lib/utils";
import { AlertTriangle, Check, ChevronDown, ChevronRight, Loader2, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Overlay } from "@/components/ui/overlay";
import { useConfirmDialog } from "@/hooks/useConfirmDialog";
import { toast } from "sonner";
import {
  fetchModelOptions,
  fetchModelRouting,
  saveModelRouting,
  type ModelOption,
  type ModelRouting,
  type ModelTaskOption,
} from "@/lib/modelPreference";

interface ModelSettingsDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** 只展示有区分度的能力标签，CHAT 是默认能力不占视觉 */
const CAPABILITY_LABEL: Record<string, string> = {
  TOOLS: "支持工具调用",
  VISION: "支持图片识别",
};

export function ModelSettingsDialog({ open, onOpenChange }: ModelSettingsDialogProps) {
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [enabled, setEnabled] = useState(false);
  const [models, setModels] = useState<ModelOption[]>([]);
  const [tasks, setTasks] = useState<ModelTaskOption[]>([]);
  const [defaultKey, setDefaultKey] = useState<string | null>(null);
  const [overrides, setOverrides] = useState<Record<string, string>>({});
  const [routing, setRouting] = useState<ModelRouting | null>(null);
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const { confirm, dialog: confirmDialog } = useConfirmDialog();

  useEffect(() => {
    if (!open) return;
    let cancelled = false;
    setLoading(true);
    Promise.all([fetchModelOptions(), fetchModelRouting()])
      .then(([opts, current]) => {
        if (cancelled) return;
        setEnabled(opts.enabled);
        setModels(opts.models);
        setTasks(opts.tasks);
        setDefaultKey(current.defaultModelKey ?? null);
        setOverrides(current.taskOverrides ?? {});
        setRouting(current);
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          toast.error(err instanceof Error ? err.message : "加载模型设置失败");
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [open]);

  // Esc / 滚动锁 / 焦点陷阱统一由 Overlay 原语处理，此处不再自维护

  const modelName = useCallback(
    (key: string | null | undefined) => {
      if (!key) return null;
      return models.find((m) => m.modelKey === key)?.displayName ?? key;
    },
    [models],
  );

  /** 某任务下可选的模型：能力不足的模型不参与，避免用户选中后必然被服务端拒绝 */
  const modelsForTask = useCallback(
    (task: ModelTaskOption) => {
      if (!task.requiredCapability) return models;
      return models.filter((m) => m.capabilities.includes(task.requiredCapability as string));
    },
    [models],
  );

  const unavailable = routing?.unavailableModelKeys ?? [];

  const taskOverridesCount = useMemo(
    () => Object.values(overrides).filter((v) => v && v.trim()).length,
    [overrides],
  );

  /** 与已加载的 routing 相比是否有未保存修改 */
  const dirty = useMemo(() => {
    if (!routing) return false;
    const loadedOverrides = routing.taskOverrides ?? {};
    const effectiveKeys = (o: Record<string, string>) =>
      Object.keys(o).filter((k) => o[k]?.trim()).sort().map((k) => `${k}=${o[k]}`);
    const sameOverrides =
      effectiveKeys(loadedOverrides).join(";") === effectiveKeys(overrides).join(";");
    return (routing.defaultModelKey ?? null) !== defaultKey || !sameOverrides;
  }, [routing, defaultKey, overrides]);

  /** 统一关闭路径：有未保存修改先确认（背景点击/Esc/X/取消全走这里，不再静默丢稿） */
  const requestClose = useCallback(async () => {
    if (dirty && enabled && !saving && !loading) {
      const ok = await confirm({
        title: "放弃未保存的修改？",
        description: "关闭后将丢失刚才调整的模型选择，已保存的设置不受影响。",
        confirmLabel: "放弃修改",
        destructive: true,
      });
      if (!ok) return;
    }
    onOpenChange(false);
  }, [dirty, enabled, saving, loading, confirm, onOpenChange]);

  const handleSave = async () => {
    setSaving(true);
    try {
      const updated = await saveModelRouting({
        defaultModelKey: defaultKey,
        taskOverrides: overrides,
      });
      setRouting(updated);
      toast.success("模型设置已保存");
      onOpenChange(false);
    } catch (err: unknown) {
      toast.error(err instanceof Error ? err.message : "保存失败");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Overlay
      open={open}
      onClose={requestClose}
      label="AI 模型设置"
      contentClassName="flex max-h-[85vh] w-[min(92vw,576px)] flex-col overflow-hidden rounded-2xl border border-border bg-background shadow-lg"
    >
      <div className="flex items-center justify-between border-b border-border/60 px-5 py-3.5">
          <div>
            <h2 className="text-[15px] font-medium">AI 模型</h2>
            <p className="mt-0.5 text-[11px] text-muted-foreground">
              选择生成内容时使用的模型，只影响你自己的账号
            </p>
          </div>
          <button
            type="button"
            onClick={requestClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
            aria-label="关闭"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto px-5 py-4">
          {loading ? (
            <div className="flex items-center justify-center py-16">
              <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
            </div>
          ) : !enabled ? (
            <div className="rounded-xl border border-border/60 bg-muted/30 px-4 py-8 text-center">
              <p className="text-[13px] text-muted-foreground">
                平台暂未开放模型自选，当前由系统统一调度
              </p>
            </div>
          ) : (
            <>
              {unavailable.length > 0 && (
                <div className="mb-4 flex items-start gap-2 rounded-xl border border-amber-500/30 bg-amber-500/5 px-3 py-2.5">
                  <AlertTriangle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-600" />
                  <p className="text-[11px] leading-relaxed text-amber-700 dark:text-amber-500">
                    你选择的
                    {unavailable.map((k) => `「${modelName(k)}」`).join("、")}
                    已下架，相关功能会自动使用平台默认模型。
                  </p>
                </div>
              )}

              <section>
                <h3 className="mb-1 text-[13px] font-medium">默认模型</h3>
                <p className="mb-3 text-[11px] text-muted-foreground">
                  所有 AI 功能默认使用这个模型
                </p>
                <div className="space-y-2">
                  <ModelRadioCard
                    selected={defaultKey === null}
                    title="跟随平台默认"
                    subtitle="由系统按功能自动匹配最合适的模型"
                    onClick={() => setDefaultKey(null)}
                  />
                  {models.map((m) => (
                    <ModelRadioCard
                      key={m.modelKey}
                      selected={defaultKey === m.modelKey}
                      title={m.displayName}
                      subtitle={m.subtitle ?? undefined}
                      capabilities={m.capabilities}
                      onClick={() => setDefaultKey(m.modelKey)}
                    />
                  ))}
                </div>
              </section>

              <section className="mt-5 border-t border-border/60 pt-4">
                <button
                  type="button"
                  onClick={() => setAdvancedOpen((v) => !v)}
                  className="flex w-full items-center gap-1.5 text-left text-[13px] font-medium"
                >
                  {advancedOpen ? (
                    <ChevronDown className="h-3.5 w-3.5" />
                  ) : (
                    <ChevronRight className="h-3.5 w-3.5" />
                  )}
                  按功能单独指定
                  {taskOverridesCount > 0 && !advancedOpen && (
                    <span className="ml-1 rounded-full bg-primary/10 px-1.5 py-0.5 text-[11px] font-normal text-primary">
                      已设置 {taskOverridesCount} 项
                    </span>
                  )}
                </button>

                {advancedOpen && (
                  <div className="mt-3 space-y-2">
                    {tasks.map((task) => {
                      const candidates = modelsForTask(task);
                      const value = overrides[task.taskType] ?? "";
                      const effective = routing?.effectiveModelKeys?.[task.taskType];
                      return (
                        <div
                          key={task.taskType}
                          className="flex flex-wrap items-center gap-2 rounded-xl border border-border/60 px-3 py-2"
                        >
                          <div className="min-w-0 flex-1">
                            <p className="text-[12px]">{task.label}</p>
                            <p className="mt-0.5 text-[11px] text-muted-foreground">
                              当前使用：{modelName(effective) ?? "—"}
                              {task.requiredCapability === "TOOLS" && "（需要工具调用能力）"}
                            </p>
                          </div>
                                                    <Select
                            value={value}
                            onChange={(e) => {
                              const next = e.target.value;
                              setOverrides((prev) => {
                                const copy = { ...prev };
                                if (!next) {
                                  delete copy[task.taskType];
                                } else {
                                  copy[task.taskType] = next;
                                }
                                return copy;
                              });
                            }}
                            className="h-8 w-auto min-w-[140px] bg-background px-2 text-[12px] md:text-[12px]"
                          >
                            <option value="">跟随默认</option>
                            {candidates.map((m) => (
                              <option key={m.modelKey} value={m.modelKey}>
                                {m.displayName}
                              </option>
                            ))}
                          </Select>
                        </div>
                      );
                    })}
                  </div>
                )}
              </section>
            </>
          )}
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-border/60 px-5 py-3">
          <Button variant="ghost" size="sm" onClick={requestClose}>
            取消
          </Button>
          <Button size="sm" onClick={handleSave} disabled={saving || loading || !enabled}>
            {saving && <Loader2 className="mr-1.5 h-3.5 w-3.5 animate-spin" />}
            保存
          </Button>
        </div>
      {confirmDialog}
    </Overlay>
  );
}

function ModelRadioCard({
  selected,
  title,
  subtitle,
  capabilities,
  onClick,
}: {
  selected: boolean;
  title: string;
  subtitle?: string;
  capabilities?: string[];
  onClick: () => void;
}) {
  const tags = (capabilities ?? []).filter((c) => CAPABILITY_LABEL[c]);
  return (
    <button
      type="button"
      onClick={onClick}
      className={cn(
        "flex w-full items-start gap-3 rounded-xl border px-3 py-2.5 text-left transition-colors",
        selected
          ? "border-primary/50 bg-primary/5"
          : "border-border/60 hover:border-border hover:bg-muted/40",
      )}
    >
      <span
        className={cn(
          "mt-0.5 flex h-4 w-4 shrink-0 items-center justify-center rounded-full border",
          selected ? "border-primary bg-primary text-primary-foreground" : "border-border",
        )}
      >
        {selected && <Check className="h-2.5 w-2.5" />}
      </span>
      <span className="min-w-0 flex-1">
        <span className="flex flex-wrap items-center gap-1.5">
          <span className="text-[13px]">{title}</span>
          {tags.map((c) => (
            <span
              key={c}
              className="rounded-full bg-muted px-1.5 py-0.5 text-[11px] text-muted-foreground"
            >
              {CAPABILITY_LABEL[c]}
            </span>
          ))}
        </span>
        {subtitle && (
          <span className="mt-0.5 block text-[11px] text-muted-foreground">{subtitle}</span>
        )}
      </span>
    </button>
  );
}
