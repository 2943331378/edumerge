/**
 * 用户模型选择 API 封装。
 *
 * 用户只能从平台已配置的模型里选，不能接入自己的 API Key。
 * 后端在保存时会二次校验模型可用性与任务能力匹配。
 */
import { request } from "./api";

export interface ModelOption {
  modelKey: string;
  displayName: string;
  subtitle?: string | null;
  provider?: string | null;
  tier?: string | null;
  /** CHAT / TOOLS / VISION */
  capabilities: string[];
}

export interface ModelTaskOption {
  taskType: string;
  label: string;
  /** 该任务要求的模型能力，前端据此置灰不满足的选项 */
  requiredCapability?: string | null;
  platformDefaultModelKey?: string | null;
}

export interface ModelOptions {
  /** 功能开关；false 时前端应隐藏入口 */
  enabled: boolean;
  models: ModelOption[];
  tasks: ModelTaskOption[];
}

export interface ModelRouting {
  enabled: boolean;
  defaultModelKey?: string | null;
  taskOverrides: Record<string, string>;
  /** 各任务实际生效的模型（含降级结果） */
  effectiveModelKeys: Record<string, string>;
  /** 已下架或不可用、但仍被用户选中的模型 */
  unavailableModelKeys: string[];
}

export function fetchModelOptions(): Promise<ModelOptions> {
  return request<ModelOptions>("/me/model-options");
}

export function fetchModelRouting(): Promise<ModelRouting> {
  return request<ModelRouting>("/me/model-routing");
}

export function saveModelRouting(payload: {
  defaultModelKey?: string | null;
  taskOverrides?: Record<string, string>;
}): Promise<ModelRouting> {
  return request<ModelRouting>("/me/model-routing", {
    method: "PUT",
    body: JSON.stringify({
      defaultModelKey: payload.defaultModelKey ?? null,
      taskOverrides: payload.taskOverrides ?? {},
    }),
  });
}
