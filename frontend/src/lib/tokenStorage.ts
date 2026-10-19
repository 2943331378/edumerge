/**
 * Token 读取的唯一入口。
 *
 * 独立于 auth-context，避免 `api.ts ↔ auth-context.tsx` 互相 import 形成循环依赖。
 * 写入/清理仍由 auth-context 与 api 的刷新逻辑负责，这里只做读取。
 */
export function getStoredToken(): string | null {
  if (typeof window === "undefined") return null;
  return localStorage.getItem("edumerge_token") ?? sessionStorage.getItem("edumerge_token");
}
