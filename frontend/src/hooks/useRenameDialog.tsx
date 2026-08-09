"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";

interface RenameOptions {
  title: string;
  description?: string;
  confirmLabel?: string;
}

/**
 * Reusable rename dialog hook — replaces native prompt().
 * Returns a JSX dialog element and an `askRename()` function that resolves
 * with the trimmed title, or `null` when the user cancels.
 */
export function useRenameDialog() {
  const [state, setState] = useState<{
    open: boolean;
    initial: string;
    value: string;
    opts: RenameOptions;
    resolve: ((value: string | null) => void) | null;
  }>({
    open: false,
    initial: "",
    value: "",
    opts: { title: "" },
    resolve: null,
  });
  const inputRef = useRef<HTMLInputElement>(null);

  const askRename = useCallback((initial: string, opts: RenameOptions) => {
    return new Promise<string | null>((resolve) => {
      setState({ open: true, initial, value: initial, opts, resolve });
    });
  }, []);

  useEffect(() => {
    if (!state.open) return;
    const frame = requestAnimationFrame(() => {
      inputRef.current?.focus();
      inputRef.current?.select();
    });
    return () => cancelAnimationFrame(frame);
  }, [state.open]);

  const handleConfirm = useCallback(() => {
    const next = state.value.trim();
    state.resolve?.(next || null);
    setState((s) => ({ ...s, open: false, resolve: null }));
  }, [state]);

  const handleCancel = useCallback(() => {
    state.resolve?.(null);
    setState((s) => ({ ...s, open: false, resolve: null }));
  }, [state]);

  const dialog = (
    <AlertDialog
      open={state.open}
      onOpenChange={(open) => {
        if (!open) handleCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{state.opts.title}</AlertDialogTitle>
          {state.opts.description && (
            <AlertDialogDescription>{state.opts.description}</AlertDialogDescription>
          )}
        </AlertDialogHeader>
        <input
          ref={inputRef}
          value={state.value}
          onChange={(e) => setState((s) => ({ ...s, value: e.target.value }))}
          onKeyDown={(e) => {
            if (e.key === "Enter") handleConfirm();
          }}
          aria-label="文稿标题"
          className="w-full rounded-lg border border-border/50 bg-muted/30 px-3 py-2 text-sm outline-none focus:border-primary/50 focus:ring-2 focus:ring-primary/10"
        />
        <AlertDialogFooter>
          <AlertDialogCancel onClick={handleCancel}>取消</AlertDialogCancel>
          <AlertDialogAction onClick={handleConfirm} disabled={!state.value.trim()}>
            {state.opts.confirmLabel ?? "保存"}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );

  return { askRename, dialog };
}
