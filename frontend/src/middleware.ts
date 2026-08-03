import { NextResponse } from "next/server";
import type { NextRequest } from "next/server";

const PUBLIC_PATHS = ["/login", "/register", "/forgot-password", "/landing", "/demo"];

export function middleware(request: NextRequest) {
  const { pathname } = request.nextUrl;
  const token = request.cookies.get("edumerge_token")?.value;

  // 未登录且访问受保护页面 → 跳转介绍页（API 路径由后端处理，不拦截）
  if (!token && !pathname.startsWith("/api") && !PUBLIC_PATHS.some((p) => pathname.startsWith(p))) {
    const landingUrl = new URL("/landing", request.url);
    return NextResponse.redirect(landingUrl);
  }

  // 已登录访问登录/注册/找回密码页 → 跳转首页
  if (token && (pathname === "/login" || pathname === "/register" || pathname === "/forgot-password")) {
    return NextResponse.redirect(new URL("/", request.url));
  }

  // 非管理员访问 /admin → 跳转首页（后端也有权限控制，前端做双重保障）
  if (pathname.startsWith("/admin") && token) {
    try {
      const payload = JSON.parse(atob(token.split(".")[1]));
      if (payload.role !== "ADMIN") {
        return NextResponse.redirect(new URL("/", request.url));
      }
    } catch {
      return NextResponse.redirect(new URL("/", request.url));
    }
  }

  return NextResponse.next();
}

export const config = {
  matcher: ["/((?!_next/static|_next/image|favicon.ico|logo_converted.svg).*)"],
};
