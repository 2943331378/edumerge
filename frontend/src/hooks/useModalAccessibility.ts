"use client";

import { useEffect, useRef, type RefObject } from "react";

/**
 * Adds Escape-to-close and initial focus for custom fixed modals.
 * Use with a card element that has `tabIndex={-1}`.
 */
export function useModalAccessibility(
  ref: RefObject<HTMLElement | null>,
  onClose: () => void,
) {
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;

  useEffect(() => {
    const root = ref.current;
    const previous = document.activeElement as HTMLElement | null;
    root?.focus();

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key !== "Escape") return;
      if (document.querySelector('[data-more-menu][data-more-open="true"]')) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      onCloseRef.current();
    };

    document.addEventListener("keydown", handleKeyDown, true);
    return () => {
      document.removeEventListener("keydown", handleKeyDown, true);
      previous?.focus?.();
    };
  }, [ref]);
}
