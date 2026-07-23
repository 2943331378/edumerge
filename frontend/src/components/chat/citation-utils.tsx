import type { ReactNode } from "react";
import { CitationChip } from "./CitationChip";
import type { SourceRef } from "./MessageBubble";

const CITATION_RE = /\[段落\s*(\d+)\]|\[(\d+)\]/g;

export function renderWithCitations(
  children: ReactNode,
  sources: SourceRef[] | undefined,
  onExpandSources?: () => void
): ReactNode {
  if (typeof children === "string") {
    return splitAndRender(children, sources, onExpandSources);
  }
  if (Array.isArray(children)) {
    return children.map((child, i) =>
      typeof child === "string"
        ? <span key={i}>{splitAndRender(child, sources, onExpandSources)}</span>
        : child
    );
  }
  return children;
}

function splitAndRender(
  text: string,
  sources: SourceRef[] | undefined,
  onExpandSources?: () => void
): ReactNode {
  if (!text.includes("[")) return text;

  const parts: ReactNode[] = [];
  let lastIndex = 0;
  const re = new RegExp(CITATION_RE.source, "g");
  let match: RegExpExecArray | null;

  while ((match = re.exec(text)) !== null) {
    if (match.index > lastIndex) {
      parts.push(text.slice(lastIndex, match.index));
    }
    const idx = parseInt(match[1] ?? match[2], 10);
    // CitationBinder: 仅当引用标号对应有效 source 时才渲染芯片，否则还原为纯文本
    const valid = sources?.some((s) => s.index === idx);
    if (valid) {
      parts.push(
        <CitationChip
          key={`cite-${match.index}`}
          index={idx}
          sources={sources}
          onExpandSources={onExpandSources}
        />
      );
    } else {
      // 无效引用 → 还原为纯文本，避免误导用户
      parts.push(`[${idx}]`);
    }
    lastIndex = re.lastIndex;
  }
  if (lastIndex < text.length) {
    parts.push(text.slice(lastIndex));
  }
  return parts.length === 1 ? parts[0] : <>{parts}</>;
}
