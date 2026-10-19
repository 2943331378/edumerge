"use client";

import { useState, useEffect } from "react";
import { useRouter } from "next/navigation";
import Link from "next/link";
import { useAuth } from "@/lib/auth-context";
import { toast } from "sonner";
import {
  LogIn, Lock, Eye, EyeOff, ArrowRight, Sparkles, Play, User as UserIcon,
  ChevronRight,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { BrandMark } from "@/components/BrandMark";


export default function LoginPage() {
  const router = useRouter();
  const auth = useAuth();

  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [rememberMe, setRememberMe] = useState(true);
  const [loading, setLoading] = useState(false);
  const [focused, setFocused] = useState<string | null>(null);
  // 空字段内联红框（提交时标记，输入即清除）— 对齐 forgot-password 表单标准
  const [fieldErrors, setFieldErrors] = useState<Record<string, boolean>>({});

  const markFieldErrors = () => {
    const next: Record<string, boolean> = {};
    if (!username.trim()) next.username = true;
    if (!password.trim()) next.password = true;
    setFieldErrors(next);
    return Object.keys(next).length > 0;
  };

  // 401 会话过期被强制登出时，api.ts 写入标记 → 落地登录页后说明原因
  useEffect(() => {
    try {
      if (sessionStorage.getItem("edumerge_auth_expired") === "1") {
        sessionStorage.removeItem("edumerge_auth_expired");
        toast.info("登录已过期，请重新登录");
      }
    } catch { /* storage 不可用时静默 */ }
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (markFieldErrors()) { toast.error("请填写用户名和密码"); return; }
    setLoading(true);
    try {
      await auth.login(username.trim(), password, rememberMe);
      toast.success("欢迎回来");
      router.push("/");
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "登录失败");
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="relative flex min-h-screen items-center justify-center overflow-hidden bg-background p-4">
      {/* ════════ Unified Background ════════ */}
      <div className="absolute inset-0">
        {/* Gradient orbs — brand terracotta only */}
        <div className="absolute left-[-10%] top-[-15%] h-[60vh] w-[60vh] rounded-full bg-primary/[0.06] blur-[120px]" />
        <div className="absolute right-[-5%] bottom-[-10%] h-[50vh] w-[50vh] rounded-full bg-primary/[0.04] blur-[100px]" />
        {/* Dot grid — spans full width */}
        <div
          className="absolute inset-0 opacity-[0.035] dark:opacity-[0.04]"
          style={{
            backgroundImage: "radial-gradient(circle, currentColor 0.8px, transparent 0.8px)",
            backgroundSize: "28px 28px",
          }}
        />
      </div>

      {/* ════════ Main Content — Two-column within one canvas ════════ */}
      <div className="relative z-10 flex w-full max-w-5xl items-center gap-8 lg:gap-12">
        {/* ─── Left: Brand ─── */}
        <div className="hidden md:flex md:w-[340px] lg:w-[400px] shrink-0 flex-col gap-6 animate-in fade-in slide-in-from-left-6 duration-700">
          <BrandMark variant="hero" showSubtitle />

          <div>
            <h2 className="text-2xl lg:text-[28px] font-bold tracking-tight leading-[1.3]">
              上传一份材料
              <br />
              <span className="text-primary">三步学好它</span>
            </h2>
            <p className="mt-3 text-sm text-muted-foreground leading-relaxed">
              读懂 → 记住 → 沉淀。AI 帮你把任何学习材料变成自己的知识体系。
            </p>
          </div>

          {/* 3 phase labels */}
          <div className="flex flex-wrap gap-2">
            {[
              { label: "读懂", accent: "text-primary border-primary/20 bg-primary/5" },
              { label: "记住", accent: "text-amber-600 dark:text-amber-400 border-amber-500/20 bg-amber-500/5" },
              { label: "沉淀", accent: "text-teal-600 dark:text-teal-400 border-teal-500/20 bg-teal-500/5" },
            ].map((p) => (
              <span
                key={p.label}
                className={cn(
                  "rounded-full border px-3 py-1.5 text-xs font-medium",
                  p.accent,
                )}
              >
                {p.label}
              </span>
            ))}
          </div>
        </div>

        {/* ─── Right: Login Form ─── */}
        <div className="flex-1 max-w-[420px] ml-auto animate-in fade-in slide-in-from-right-6 duration-700">
          {/* Mobile logo + headline */}
          <div className="mb-7 flex flex-col items-center gap-3 md:hidden">
            <BrandMark variant="hero" showSubtitle />
            <p className="text-xs text-muted-foreground">AI 驱动的零幻觉学习伴侣</p>
          </div>

          {/* Desktop header */}
          <div className="hidden md:block mb-6">
            <h1 className="text-xl font-bold tracking-tight">欢迎回来</h1>
            <p className="mt-1 text-sm text-muted-foreground">登录你的 EduMerge 账号</p>
          </div>

          {/* Form card — glass effect */}
          <div className="rounded-2xl border border-border/50 bg-card/70 backdrop-blur-xl p-6 shadow-lg shadow-black/[0.04] dark:shadow-black/20">
            <form onSubmit={handleSubmit} className="space-y-4">
              {/* Username */}
              <div className="space-y-1.5">
                <label htmlFor="login-username" className="text-xs font-medium uppercase tracking-widest text-muted-foreground">用户名</label>
                <div className="relative">
                  <UserIcon className={cn(
                    "absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 transition-colors duration-200",
                    focused === "username" ? "text-primary" : "text-muted-foreground/40",
                  )} />
                  <input
                    id="login-username"
                    name="username"
                    type="text"
                    autoComplete="username"
                    value={username}
                    onChange={(e) => { setUsername(e.target.value); if (fieldErrors.username) setFieldErrors((p) => ({ ...p, username: false })); }}
                    onFocus={() => setFocused("username")}
                    onBlur={() => setFocused(null)}
                    placeholder="输入用户名或邮箱"
                    className={cn(
                      "h-11 w-full rounded-xl border bg-background/60 pl-10 pr-4 text-sm",
                      "placeholder:text-muted-foreground/35 transition-all duration-200",
                      "border-border/50 hover:border-border",
                      "focus:border-primary/40 focus:outline-none focus:ring-[3px] focus:ring-primary/[0.08]",
                      fieldErrors.username && "border-destructive/60 focus:border-destructive/60 focus:ring-destructive/10",
                    )}
                    autoFocus
                  />
                </div>
              </div>

              {/* Password */}
              <div className="space-y-1.5">
                <label htmlFor="login-password" className="text-xs font-medium uppercase tracking-widest text-muted-foreground">密码</label>
                <div className="relative">
                  <Lock className={cn(
                    "absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 transition-colors duration-200",
                    focused === "password" ? "text-primary" : "text-muted-foreground/40",
                  )} />
                  <input
                    id="login-password"
                    name="password"
                    type={showPassword ? "text" : "password"}
                    autoComplete="current-password"
                    value={password}
                    onChange={(e) => { setPassword(e.target.value); if (fieldErrors.password) setFieldErrors((p) => ({ ...p, password: false })); }}
                    onFocus={() => setFocused("password")}
                    onBlur={() => setFocused(null)}
                    placeholder="输入密码"
                    className={cn(
                      "h-11 w-full rounded-xl border bg-background/60 pl-10 pr-10 text-sm",
                      "placeholder:text-muted-foreground/35 transition-all duration-200",
                      "border-border/50 hover:border-border",
                      "focus:border-primary/40 focus:outline-none focus:ring-[3px] focus:ring-primary/[0.08]",
                      fieldErrors.password && "border-destructive/60 focus:border-destructive/60 focus:ring-destructive/10",
                    )}
                  />
                  <button
                    type="button"
                    onClick={() => setShowPassword(v => !v)}
                    aria-label={showPassword ? "隐藏密码" : "显示密码"}
                    className="absolute right-3 top-1/2 -translate-y-1/2 text-muted-foreground/30 hover:text-foreground transition-colors"
                  >
                    {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                  </button>
                </div>
              </div>

              {/* Remember + forgot */}
              <div className="flex items-center justify-between">
                <label htmlFor="login-remember" className="flex items-center gap-2 cursor-pointer select-none group">
                  <input
                    id="login-remember"
                    type="checkbox"
                    checked={rememberMe}
                    onChange={(e) => setRememberMe(e.target.checked)}
                    className="h-3.5 w-3.5 rounded border-border text-primary focus:ring-primary/20"
                  />
                  <span className="text-xs text-muted-foreground group-hover:text-foreground transition-colors">记住登录</span>
                </label>
                <Link href="/forgot-password" className="text-xs text-muted-foreground hover:text-primary transition-colors">
                  忘记密码？
                </Link>
              </div>

              {/* Submit — loading 保留文案；流光仅在加载态出现（常驻流光属无意义动效） */}
              <button
                type="submit"
                disabled={loading}
                className={cn(
                  "relative flex h-11 w-full items-center justify-center gap-2 rounded-xl text-sm font-semibold transition-all duration-200",
                  "bg-primary text-primary-foreground",
                  "shadow-lg shadow-primary/20 hover:shadow-lg hover:shadow-primary/30",
                  "hover:brightness-110 active:scale-[0.98]",
                  "disabled:opacity-50 disabled:cursor-not-allowed disabled:hover:scale-100",
                  "overflow-hidden",
                )}
              >
                {loading && (
                  <div className="absolute inset-0 -translate-x-full bg-gradient-to-r from-transparent via-white/15 to-transparent animate-[shimmer_2.5s_ease-in-out_infinite]" />
                )}
                {loading ? (
                  <><Sparkles className="h-4 w-4 animate-spin" />登录中…</>
                ) : (
                  <><LogIn className="h-4 w-4" />登录<ArrowRight className="h-4 w-4" /></>
                )}
              </button>
            </form>
          </div>

          {/* Footer */}
          <div className="mt-5 flex flex-col items-center gap-3">
            <p className="text-[13px] text-muted-foreground">
              还没有账号？{" "}
              <Link href="/register" className="text-primary hover:underline font-semibold underline-offset-2">立即注册</Link>
            </p>
            <Link
              href="/demo"
              className="group inline-flex items-center gap-1.5 text-[12px] text-muted-foreground/60 hover:text-primary transition-colors"
            >
              <Play className="h-3 w-3" />
              先体验演示
              <ChevronRight className="h-3 w-3 opacity-0 -translate-x-1 group-hover:opacity-100 group-hover:translate-x-0 transition-all" />
            </Link>
          </div>
        </div>
      </div>

      {/* Animations */}
      <style jsx global>{`
        @keyframes shimmer { 0% { transform: translateX(-100%); } 100% { transform: translateX(100%); } }
        @keyframes drift1 { 0%, 100% { transform: translate(0, 0); } 33% { transform: translate(30px, -20px); } 66% { transform: translate(-15px, 15px); } }
        @keyframes drift2 { 0%, 100% { transform: translate(0, 0); } 33% { transform: translate(-25px, 15px); } 66% { transform: translate(20px, -25px); } }
        @keyframes drift3 { 0%, 100% { transform: translate(0, 0); } 50% { transform: translate(15px, -30px); } }
      `}</style>
    </div>
  );
}
