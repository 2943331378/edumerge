"use client";

import { useState, useEffect } from "react";
import { useRouter } from "next/navigation";
import Link from "next/link";
import { useAuth } from "@/lib/auth-context";
import { toast } from "sonner";
import {
  Mail, KeyRound, Lock, Eye, EyeOff, ArrowRight, Sparkles, Play,
  ChevronRight, ShieldCheck,
} from "lucide-react";
import { cn } from "@/lib/utils";
import { BrandMark } from "@/components/BrandMark";

const STEPS = ["邮箱", "验证码", "完成"];

export default function ForgotPasswordPage() {
  const router = useRouter();
  const auth = useAuth();

  const [step, setStep] = useState<1 | 2 | 3>(1);
  const [email, setEmail] = useState("");
  const [code, setCode] = useState("");
  const [password, setPassword] = useState("");
  const [confirmPassword, setConfirmPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [sending, setSending] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [countdown, setCountdown] = useState(0); // 60s 重发冷却
  const [focused, setFocused] = useState<string | null>(null);

  // 倒计时 — setTimeout 驱动，组件卸载时清理
  useEffect(() => {
    if (countdown <= 0) return;
    const t = setTimeout(() => setCountdown((c) => c - 1), 1000);
    return () => clearTimeout(t);
  }, [countdown]);

  const handleSendCode = async () => {
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) { toast.error("邮箱格式不正确"); return; }
    setSending(true);
    try {
      await auth.forgotPassword(email.trim());
      // 清空残留状态，防止换邮箱/重发后旧验证码混入提交
      setCode("");
      setPassword("");
      setConfirmPassword("");
      toast.success("验证码已发送，请查收邮件");
      setCountdown(60);
      setStep(2);
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "发送失败，请稍后重试");
    } finally {
      setSending(false);
    }
  };

  const handleReset = async () => {
    if (!/^\d{6}$/.test(code.trim())) { toast.error("请输入 6 位数字验证码"); return; }
    if (password.length < 6) { toast.error("密码至少需要 6 个字符"); return; }
    if (password !== confirmPassword) { toast.error("两次输入的密码不一致"); return; }

    setSubmitting(true);
    try {
      await auth.resetPassword(email.trim(), code.trim(), password);
      setStep(3);
    } catch (err) {
      toast.error(err instanceof Error ? err.message : "重置失败，请重试");
    } finally {
      setSubmitting(false);
    }
  };

  /** 表单提交统一分发 — Step 1 回车 = 发送验证码；Step 2 提交 = 重置密码 */
  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (step === 1) {
      handleSendCode();
    } else {
      handleReset();
    }
  };

  const inputCls = cn(
    "h-11 w-full rounded-xl border bg-background/60 text-sm",
    "placeholder:text-muted-foreground/35 transition-all duration-200",
    "border-border/50 hover:border-border",
    "focus:border-primary/40 focus:outline-none focus:ring-[3px] focus:ring-primary/[0.08]",
  );

  return (
    <div className="relative flex min-h-screen items-center justify-center overflow-hidden bg-background p-4">
      {/* ════════ Unified Background ════════ */}
      <div className="absolute inset-0">
        <div className="absolute left-[-10%] top-[-15%] h-[60vh] w-[60vh] rounded-full bg-primary/[0.06] blur-[120px]" />
        <div className="absolute right-[-5%] bottom-[-10%] h-[50vh] w-[50vh] rounded-full bg-primary/[0.04] blur-[100px]" />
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
              忘记密码？
              <br />
              <span className="text-primary">别担心，马上找回</span>
            </h2>
            <p className="mt-3 text-sm text-muted-foreground leading-relaxed">
              通过注册邮箱验证身份，重新设置你的登录密码。
            </p>
          </div>

          {/* Trust hints */}
          <div className="flex flex-wrap gap-2">
            {[
              { label: "邮箱验证", accent: "text-primary border-primary/20 bg-primary/5" },
              { label: "5 分钟有效", accent: "text-amber-600 dark:text-amber-400 border-amber-500/20 bg-amber-500/5" },
              { label: "立即恢复", accent: "text-teal-600 dark:text-teal-400 border-teal-500/20 bg-teal-500/5" },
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

        {/* ─── Right: Reset Form ─── */}
        <div className="flex-1 max-w-[420px] ml-auto animate-in fade-in slide-in-from-right-6 duration-700">
          {/* Mobile logo + headline */}
          <div className="mb-7 flex flex-col items-center gap-3 md:hidden">
            <BrandMark variant="hero" showSubtitle />
            <div className="text-center">
              <h1 className="text-lg font-semibold tracking-tight">找回密码</h1>
              <p className="mt-0.5 text-xs text-muted-foreground">通过邮箱验证码重置密码</p>
            </div>
          </div>

          {/* Desktop header */}
          <div className="hidden md:block mb-6">
            <h1 className="text-xl font-bold tracking-tight">找回密码</h1>
            <p className="mt-1 text-sm text-muted-foreground">通过邮箱验证码重置你的登录密码</p>
          </div>

          {/* Step indicator */}
          <div className="flex items-center gap-2 mb-5">
            {STEPS.map((label, i) => {
              const idx = i + 1;
              const active = step >= idx;
              return (
                <div key={label} className="flex items-center gap-2">
                  {i > 0 && <div className={cn("flex-1 h-px transition-all", active ? "bg-primary" : "bg-border/50")} />}
                  <div className="flex items-center gap-2">
                    <div className={cn("flex h-6 w-6 items-center justify-center rounded-full text-[11px] font-bold transition-all", active ? "bg-primary text-white" : "bg-muted text-muted-foreground")}>{idx}</div>
                    <span className={cn("text-xs font-medium transition-colors", active ? "text-foreground" : "text-muted-foreground")}>{label}</span>
                  </div>
                </div>
              );
            })}
          </div>

          {/* Form card */}
          <div className="rounded-2xl border border-border/50 bg-card/70 backdrop-blur-xl p-6 shadow-lg shadow-black/[0.04] dark:shadow-black/20">
            {step === 3 ? (
              /* ─── Step 3: Success ─── */
              <div className="flex flex-col items-center gap-4 py-6 text-center animate-in fade-in duration-500">
                <div className="flex h-14 w-14 items-center justify-center rounded-full bg-primary/10 text-primary">
                  <ShieldCheck className="h-7 w-7" />
                </div>
                <div>
                  <h2 className="text-lg font-bold tracking-tight">密码重置成功</h2>
                  <p className="mt-1.5 text-sm text-muted-foreground">请使用新密码登录你的账号</p>
                </div>
                <button
                  type="button"
                  onClick={() => router.push("/login")}
                  className={cn(
                    "relative flex h-11 w-full items-center justify-center gap-2 rounded-xl text-sm font-semibold transition-all duration-200",
                    "bg-primary text-primary-foreground",
                    "shadow-lg shadow-primary/20 hover:shadow-lg hover:shadow-primary/30",
                    "hover:brightness-110 active:scale-[0.98]",
                    "overflow-hidden",
                  )}
                >
                  <div className="absolute inset-0 -translate-x-full bg-gradient-to-r from-transparent via-white/15 to-transparent animate-[shimmer_2.5s_ease-in-out_infinite]" />
                  <>去登录<ArrowRight className="h-4 w-4" /></>
                </button>
              </div>
            ) : (
              /* ─── Step 1 / 2: Form ─── */
              <form onSubmit={handleSubmit} className="space-y-4">
                {step === 1 ? (
                  <div className="space-y-1.5">
                    <label htmlFor="fp-email" className="text-xs font-medium uppercase tracking-widest text-muted-foreground">注册邮箱</label>
                    <div className="relative">
                      <Mail className={cn("absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 transition-colors duration-200", focused === "email" ? "text-primary" : "text-muted-foreground/40")} />
                      <input
                        id="fp-email"
                        type="email"
                        value={email}
                        onChange={(e) => setEmail(e.target.value)}
                        onFocus={() => setFocused("email")}
                        onBlur={() => setFocused(null)}
                        placeholder="your@email.com"
                        className={cn(inputCls, "pl-10 pr-4")}
                        autoFocus
                      />
                    </div>
                    <p className="text-xs text-muted-foreground/60 pt-0.5">验证码将发送至你的注册邮箱，5 分钟内有效</p>
                  </div>
                ) : (
                  <>
                    {/* Summary badge */}
                    <div className="rounded-lg bg-primary/5 border border-primary/15 px-3 py-2 flex items-center gap-2">
                      <div className="flex h-7 w-7 items-center justify-center rounded-full bg-primary/10 text-primary text-[11px] font-bold">{email[0]?.toUpperCase()}</div>
                      <div className="min-w-0">
                        <p className="text-[13px] font-medium truncate">验证码已发送至</p>
                        <p className="text-xs text-muted-foreground truncate">{email}</p>
                      </div>
                    </div>

                    {/* Code */}
                    <div className="space-y-1.5">
                      <label htmlFor="fp-code" className="text-xs font-medium uppercase tracking-widest text-muted-foreground">验证码</label>
                      <div className="relative">
                        <KeyRound className={cn("absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 transition-colors duration-200", focused === "code" ? "text-primary" : "text-muted-foreground/40")} />
                        <input
                          id="fp-code"
                          type="text"
                          inputMode="numeric"
                          maxLength={6}
                          value={code}
                          onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))}
                          onFocus={() => setFocused("code")}
                          onBlur={() => setFocused(null)}
                          placeholder="6 位数字验证码"
                          className={cn(inputCls, "pl-10 pr-24")}
                          autoFocus
                        />
                        <button
                          type="button"
                          onClick={handleSendCode}
                          disabled={countdown > 0 || sending}
                          className="absolute right-3 top-1/2 -translate-y-1/2 text-xs font-medium text-primary hover:underline underline-offset-2 disabled:text-muted-foreground/40 disabled:hover:no-underline transition-colors"
                        >
                          {sending ? "发送中…" : countdown > 0 ? `重新发送 (${countdown}s)` : "重新发送"}
                        </button>
                      </div>
                    </div>

                    {/* New password */}
                    <div className="space-y-1.5">
                      <label htmlFor="fp-password" className="text-xs font-medium uppercase tracking-widest text-muted-foreground">新密码</label>
                      <div className="relative">
                        <Lock className={cn("absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 transition-colors duration-200", focused === "password" ? "text-primary" : "text-muted-foreground/40")} />
                        <input
                          id="fp-password"
                          type={showPassword ? "text" : "password"}
                          value={password}
                          onChange={(e) => setPassword(e.target.value)}
                          onFocus={() => setFocused("password")}
                          onBlur={() => setFocused(null)}
                          placeholder="至少 6 个字符"
                          className={cn(inputCls, "pl-10 pr-10")}
                        />
                        <button
                          type="button"
                          onClick={() => setShowPassword((v) => !v)}
                          aria-label={showPassword ? "隐藏密码" : "显示密码"}
                          className="absolute right-3 top-1/2 -translate-y-1/2 text-muted-foreground/30 hover:text-foreground transition-colors"
                        >
                          {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                        </button>
                      </div>
                      {password.length > 0 && (
                        <div className="flex gap-1 pt-1">
                          {[3, 6, 9, 12].map((threshold, i) => (
                            <div key={i} className={cn("h-1 flex-1 rounded-full transition-all", password.length >= threshold ? (password.length >= 12 ? "bg-primary" : password.length >= 8 ? "bg-amber-500" : "bg-rose-500") : "bg-muted")} />
                          ))}
                        </div>
                      )}
                    </div>

                    {/* Confirm password */}
                    <div className="space-y-1.5">
                      <label htmlFor="fp-confirm" className="text-xs font-medium uppercase tracking-widest text-muted-foreground">确认新密码</label>
                      <div className="relative">
                        <Lock className={cn("absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 transition-colors duration-200", focused === "confirm" ? "text-primary" : "text-muted-foreground/40")} />
                        <input
                          id="fp-confirm"
                          type={showPassword ? "text" : "password"}
                          value={confirmPassword}
                          onChange={(e) => setConfirmPassword(e.target.value)}
                          onFocus={() => setFocused("confirm")}
                          onBlur={() => setFocused(null)}
                          placeholder="再次输入新密码"
                          className={cn(
                            inputCls, "pl-10 pr-10",
                            confirmPassword && password !== confirmPassword && "border-rose-500/40 focus:border-rose-500/40 focus:ring-rose-500/[0.08]",
                            confirmPassword && password === confirmPassword && confirmPassword.length > 0 && "border-primary/40",
                          )}
                        />
                        {confirmPassword && password === confirmPassword && confirmPassword.length > 0 && (
                          <div className="absolute right-3 top-1/2 -translate-y-1/2 text-primary">
                            <svg className="h-4 w-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2.5}><path strokeLinecap="round" strokeLinejoin="round" d="M5 13l4 4L19 7" /></svg>
                          </div>
                        )}
                      </div>
                      {confirmPassword && password !== confirmPassword && <p className="text-xs text-rose-500">两次输入的密码不一致</p>}
                    </div>
                  </>
                )}

                {/* Actions */}
                <div className="flex gap-2 pt-1">
                  {step === 2 && (
                    <button
                      type="button"
                      onClick={() => setStep(1)}
                      className="flex h-11 items-center justify-center gap-1 rounded-xl border border-border/50 px-4 text-sm text-muted-foreground hover:text-foreground hover:bg-muted transition-all"
                    >
                      返回
                    </button>
                  )}
                  <button
                    type={step === 1 ? "button" : "submit"}
                    onClick={step === 1 ? handleSendCode : undefined}
                    disabled={sending || submitting || (step === 2 && (!code || !password || !confirmPassword || password !== confirmPassword))}
                    className={cn(
                      "relative flex h-11 flex-1 items-center justify-center gap-2 rounded-xl text-sm font-semibold transition-all duration-200",
                      "bg-primary text-primary-foreground shadow-lg shadow-primary/20 hover:shadow-lg hover:shadow-primary/30",
                      "hover:brightness-110 active:scale-[0.98]",
                      "disabled:opacity-50 disabled:cursor-not-allowed disabled:hover:scale-100",
                      "overflow-hidden",
                    )}
                  >
                    <div className="absolute inset-0 -translate-x-full bg-gradient-to-r from-transparent via-white/15 to-transparent animate-[shimmer_2.5s_ease-in-out_infinite]" />
                    {(sending || submitting) ? <Sparkles className="h-4 w-4 animate-spin" /> : step === 1 ? (
                      <>发送验证码<ArrowRight className="h-4 w-4" /></>
                    ) : (
                      <><KeyRound className="h-4 w-4" />重置密码</>
                    )}
                  </button>
                </div>
              </form>
            )}
          </div>

          {/* Footer */}
          <div className="mt-5 flex flex-col items-center gap-3">
            <p className="text-[13px] text-muted-foreground">
              想起密码了？{" "}
              <Link href="/login" className="text-primary hover:underline font-semibold underline-offset-2">返回登录</Link>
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
      `}</style>
    </div>
  );
}
