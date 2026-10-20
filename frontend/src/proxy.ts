import { NextResponse } from "next/server";
import type { NextRequest } from "next/server";

const PUBLIC_PATHS = ["/login", "/register", "/forgot-password", "/landing", "/demo"];

/** 只校验 JWT 的 exp（Edge 运行时无法验签）；refresh 有效也视为已登录，交给 API 层刷新。 */
function isTokenFresh(token: string | undefined): boolean {
  if (!token) return false;
  try {
    const payload = JSON.parse(atob(token.split(".")[1] ?? ""));
    return typeof payload.exp !== "number" || payload.exp * 1000 > Date.now();
  } catch {
    return false;
  }
}

export function proxy(request: NextRequest) {
  const { pathname } = request.nextUrl;
  const accessToken = request.cookies.get("edumerge_token")?.value;
  const refreshToken = request.cookies.get("edumerge_refresh")?.value;
  const token = accessToken ?? refreshToken;
  const authenticated = isTokenFresh(accessToken) || isTokenFresh(refreshToken);

  const respond = (response: NextResponse) => {
    if (token && !authenticated) {
      // 过期/损坏的 Cookie 主动清掉，避免 /login → / 的重定向循环
      response.cookies.delete("edumerge_token");
      response.cookies.delete("edumerge_refresh");
    }
    return response;
  };

  // 未登录且访问受保护页面 → 跳转介绍页（API 路径由后端处理，不拦截）
  if (!authenticated && !pathname.startsWith("/api") && !PUBLIC_PATHS.some((p) => pathname.startsWith(p))) {
    return respond(NextResponse.redirect(new URL("/landing", request.url)));
  }

  // 已登录访问登录/注册/找回密码页 → 跳转首页
  if (authenticated && (pathname === "/login" || pathname === "/register" || pathname === "/forgot-password")) {
    return NextResponse.redirect(new URL("/", request.url));
  }

  // 非管理员访问 /admin → 跳转首页（后端也有权限控制，前端做双重保障）
  if (pathname.startsWith("/admin") && accessToken) {
    try {
      const payload = JSON.parse(atob(accessToken.split(".")[1]));
      if (payload.role !== "ADMIN") {
        return NextResponse.redirect(new URL("/", request.url));
      }
    } catch {
      return NextResponse.redirect(new URL("/", request.url));
    }
  }

  return respond(NextResponse.next());
}

export const config = {
  matcher: ["/((?!_next/static|_next/image|favicon.ico|logo-mark.svg).*)"],
};
