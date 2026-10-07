"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { cn } from "@/lib/utils";

interface OverlayProps {
  open: boolean;
  onClose: () => void;
  children: ReactNode;
  /** 内容形态：居中卡片 / 右侧抽屉 / 底部抽屉 */
  variant?: "center" | "drawer" | "sheet";
  /** 无障碍标签 */
  label?: string;
  /** 背景点击是否关闭（含未保存内容的表单传 false 自行处理关闭确认） */
  closeOnBackdrop?: boolean;
  /** 附加到内容容器的类（宽度/圆角/背景由调用方定，保持各弹层视觉自主） */
  contentClassName?: string;
  /** 进出场时长（ms）；出场恒短于进场 */
  duration?: number;
}

const FOCUSABLE_SELECTOR =
  'button:not([disabled]), [href], input:not([disabled]), textarea:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

/**
 * 弹层原语 — 统一 Modal/Drawer/Sheet 的空间行为：
 * 进场 200ms / 出场 150ms（出场短于进场，符合"关闭要比打开快"的动效原则）、
 * Esc 关闭、焦点陷阱、body 滚动锁、关闭后焦点还原到触发元素。
 * 出场动画期间保持挂载（状态机），避免"啪地消失"。
 * reduced-motion 由 globals.css 全局开关兜底。
 */
export function Overlay({
  open,
  onClose,
  children,
  variant = "center",
  label,
  closeOnBackdrop = true,
  contentClassName,
  duration = 200,
}: OverlayProps) {
  const [mounted, setMounted] = useState(open);
  const [exiting, setExiting] = useState(false);
  const panelRef = useRef<HTMLDivElement>(null);
  const restoreFocusRef = useRef<HTMLElement | null>(null);
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  // 挂载/卸载状态机：open → mount；close → 播放出场动画后卸载
  useEffect(() => {
    if (open) {
      setMounted(true);
      setExiting(false);
      return;
    }
    if (mounted) {
      setExiting(true);
      const t = setTimeout(() => {
        setMounted(false);
        setExiting(false);
      }, 150);
      return () => clearTimeout(t);
    }
  }, [open, mounted]);

  // Esc / 焦点陷阱 / 滚动锁 / 焦点还原（仅随挂载周期运行，不随回调身份抖动）
  useEffect(() => {
    if (!mounted) return;
    restoreFocusRef.current = document.activeElement as HTMLElement | null;
    const focusTimer = setTimeout(() => {
      const els = panelRef.current?.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR);
      els?.[0]?.focus();
    }, 50);

    const handleKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        onCloseRef.current();
        return;
      }
      if (e.key !== "Tab" || !panelRef.current) return;
      const els = panelRef.current.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR);
      if (els.length === 0) return;
      const first = els[0];
      const last = els[els.length - 1];
      if (e.shiftKey && document.activeElement === first) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && document.activeElement === last) {
        e.preventDefault();
        first.focus();
      }
    };
    document.addEventListener("keydown", handleKey);
    const prevOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      clearTimeout(focusTimer);
      document.removeEventListener("keydown", handleKey);
      document.body.style.overflow = prevOverflow;
      restoreFocusRef.current?.focus?.();
    };
  }, [mounted]);

  if (!mounted) return null;

  const motion = exiting
    ? variant === "drawer"
      ? "animate-out fade-out slide-out-to-right duration-150"
      : variant === "sheet"
        ? "animate-out fade-out slide-out-to-bottom duration-150"
        : "animate-out fade-out zoom-out-95 duration-150"
    : variant === "drawer"
      ? "animate-in fade-in slide-in-from-right"
      : variant === "sheet"
        ? "animate-in fade-in slide-in-from-bottom"
        : "animate-in fade-in zoom-in-95";

  return (
    <>
      <div
        className={cn(
          "fixed inset-0 z-50 bg-black/40 backdrop-blur-sm transition-opacity duration-150",
          exiting ? "opacity-0" : "opacity-100",
        )}
        onClick={closeOnBackdrop ? onCloseRef.current : undefined}
        aria-hidden="true"
      />
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-label={label}
        className={cn(
          "fixed z-50 outline-none",
          variant === "center" && "left-1/2 top-1/2 max-h-[85vh] w-[min(92vw,460px)] -translate-x-1/2 -translate-y-1/2 overflow-y-auto",
          variant === "drawer" && "bottom-0 right-0 top-0 w-[min(92vw,460px)]",
          variant === "sheet" && "inset-x-0 bottom-0 top-auto max-h-[85vh]",
          motion,
          contentClassName,
        )}
        style={!exiting ? { animationDuration: `${duration}ms` } : undefined}
      >
        {children}
      </div>
    </>
  );
}
