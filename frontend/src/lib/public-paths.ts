/**
 * 未登录也可访问的路径前缀。
 *
 * <p>两处共用：`proxy.ts`（决定是否重定向到 /landing）与 `AuthProvider`
 * （决定是否向后端校验 Cookie）。历史上是两份硬编码列表，新增公开页时
 * 只改一处就会出现「能打开页面但一进来就被踢去登录」的诡异现象。
 */
export const PUBLIC_PATHS = [
  "/login",
  "/register",
  "/forgot-password",
  "/landing",
  "/demo",
  "/pricing",
] as const;
