"use client";

import { createContext, useContext, useState, useCallback, useEffect, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { logoutApi, request } from "./api";

interface UserInfo {
  id: number;
  username: string;
  email: string;
  displayName: string;
  role?: string;
  autoPrepare?: number;
}

interface AuthState {
  user: UserInfo | null;
  token: string | null;
  loading: boolean;
  login: (username: string, password: string, rememberMe?: boolean) => Promise<void>;
  register: (username: string, email: string, password: string, displayName: string, code: string) => Promise<void>;
  sendRegisterCode: (email: string) => Promise<void>;
  forgotPassword: (email: string) => Promise<void>;
  resetPassword: (email: string, code: string, newPassword: string) => Promise<void>;
  logout: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

const LEGACY_TOKEN_KEY = "edumerge_token";
const LEGACY_REFRESH_KEY = "edumerge_refresh_token";
const USER_KEY = "edumerge_user";
const BASE = process.env.NEXT_PUBLIC_API_BASE ?? "/api";
const PUBLIC_PATHS = ["/login", "/register", "/forgot-password", "/landing", "/demo"];

/** 浏览器主路径用 HttpOnly Cookie 认证；localStorage 只保存非敏感的用户展示信息。 */
function clearLegacyTokens() {
  localStorage.removeItem(LEGACY_TOKEN_KEY);
  localStorage.removeItem(LEGACY_REFRESH_KEY);
  sessionStorage.removeItem(LEGACY_TOKEN_KEY);
  sessionStorage.removeItem(LEGACY_REFRESH_KEY);
}

function isPublicPath() {
  if (typeof window === "undefined") return true;
  return PUBLIC_PATHS.some((p) => window.location.pathname.startsWith(p));
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserInfo | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const queryClient = useQueryClient();

  useEffect(() => {
    clearLegacyTokens();
    // rememberMe=true 存 localStorage；false 存 sessionStorage。token 本身只存在于 HttpOnly Cookie。
    const savedUser = localStorage.getItem(USER_KEY) ?? sessionStorage.getItem(USER_KEY);
    if (!savedUser) {
      setLoading(false);
      return;
    }
    try {
      const parsed: UserInfo = JSON.parse(savedUser);
      setToken("cookie");
      setUser(parsed);
    } catch {
      localStorage.removeItem(USER_KEY);
      sessionStorage.removeItem(USER_KEY);
    }
    setLoading(false);

    // 受保护页面用后端校验 Cookie；401 会由 request() 统一跳登录页。
    if (!isPublicPath()) {
      void request<UserInfo>("/auth/profile").then((fresh) => setUser(fresh)).catch(() => {});
    }
  }, []);

  const saveAuth = useCallback((u: UserInfo, rememberMe = true) => {
    // 换账号/重新登录时清空上一个用户的查询缓存（sessions/通知/看板等）
    queryClient.clear();
    clearLegacyTokens();
    localStorage.removeItem(USER_KEY);
    sessionStorage.removeItem(USER_KEY);
    const storage = rememberMe ? localStorage : sessionStorage;
    storage.setItem(USER_KEY, JSON.stringify(u));
    // 仅作为“已登录”布尔标记，不是凭证；页面权限由后端 Cookie 校验。
    setToken("cookie");
    setUser(u);
  }, [queryClient]);

  const logout = useCallback(async () => {
    // 先让服务端拉黑 token 并清 HttpOnly Cookie，再清本地状态，避免 /login → / 的竞态回弹
    await logoutApi();
    queryClient.clear();
    clearLegacyTokens();
    localStorage.removeItem(USER_KEY);
    sessionStorage.removeItem(USER_KEY);
    setToken(null);
    setUser(null);
  }, [queryClient]);

  const login = useCallback(async (username: string, password: string, rememberMe = true) => {
    const res = await fetch(`${BASE}/auth/login`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      credentials: "same-origin",
      body: JSON.stringify({ username, password, rememberMe }),
    });
    if (res.status === 401) {
      logout();
      throw new Error("用户名或密码错误");
    }
    if (!res.ok) {
      let msg = `请求失败 (${res.status})`;
      try { msg = (await res.json()).message ?? msg; } catch { /* non-JSON response */ }
      throw new Error(msg);
    }
    let json;
    try { json = await res.json(); } catch { throw new Error("服务器返回了无效的数据格式"); }
    if (json.code !== 0) throw new Error(json.message ?? "登录失败");
    saveAuth(json.data.user, rememberMe);
  }, [logout, saveAuth]);

  const sendRegisterCode = useCallback(async (email: string) => {
    const res = await fetch(`${BASE}/auth/send-register-code`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email }),
    });
    if (!res.ok) {
      let msg = `请求失败 (${res.status})`;
      try { msg = (await res.json()).message ?? msg; } catch { /* non-JSON response */ }
      throw new Error(msg);
    }
    let json;
    try { json = await res.json(); } catch { throw new Error("服务器返回了无效的数据格式"); }
    if (json.code !== 0) throw new Error(json.message ?? "发送失败");
  }, []);

  const register = useCallback(async (username: string, email: string, password: string, displayName: string, code: string) => {
    const res = await fetch(`${BASE}/auth/register`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      credentials: "same-origin",
      body: JSON.stringify({ username, email, password, displayName, code }),
    });
    if (res.status === 401) {
      logout();
      throw new Error("认证已过期，请重新登录");
    }
    if (!res.ok) {
      let msg = `请求失败 (${res.status})`;
      try { msg = (await res.json()).message ?? msg; } catch { /* non-JSON response */ }
      throw new Error(msg);
    }
    let json;
    try { json = await res.json(); } catch { throw new Error("服务器返回了无效的数据格式"); }
    if (json.code !== 0) throw new Error(json.message ?? "注册失败");
    saveAuth(json.data.user, true);
  }, [logout, saveAuth]);

  const forgotPassword = useCallback(async (email: string) => {
    const res = await fetch(`${BASE}/auth/forgot-password`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email }),
    });
    if (!res.ok) {
      let msg = `请求失败 (${res.status})`;
      try { msg = (await res.json()).message ?? msg; } catch { /* non-JSON response */ }
      throw new Error(msg);
    }
    let json;
    try { json = await res.json(); } catch { throw new Error("服务器返回了无效的数据格式"); }
    if (json.code !== 0) throw new Error(json.message ?? "发送失败");
  }, []);

  const resetPassword = useCallback(async (email: string, code: string, newPassword: string) => {
    const res = await fetch(`${BASE}/auth/reset-password`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ email, code, newPassword }),
    });
    if (!res.ok) {
      let msg = `请求失败 (${res.status})`;
      try { msg = (await res.json()).message ?? msg; } catch { /* non-JSON response */ }
      throw new Error(msg);
    }
    let json;
    try { json = await res.json(); } catch { throw new Error("服务器返回了无效的数据格式"); }
    if (json.code !== 0) throw new Error(json.message ?? "重置失败");
  }, []);

  return (
    <AuthContext.Provider value={{ user, token, loading, login, register, sendRegisterCode, forgotPassword, resetPassword, logout }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used within AuthProvider");
  return ctx;
}
