"use client";

import { Suspense } from "react";
import { useSearchParams } from "next/navigation";
import { AppShell } from "@/components/shell/AppShell";
import { SourceReader } from "@/components/chat/SourceReader";
import { parseSourceParams } from "@/lib/source";

/** 深链 /source?documentId=UUID&chunk=索引 —— 参数解析在此完成，阅读器只接收合法 target */
function SourcePageContent() {
  const params = useSearchParams();
  const parsed = parseSourceParams({
    documentId: params.get("documentId"),
    chunk: params.get("chunk"),
  });
  return <SourceReader target={parsed.ok ? parsed.target : null} />;
}

export default function SourcePage() {
  return (
    <AppShell>
      <Suspense fallback={<div className="flex-1" />}>
        <SourcePageContent />
      </Suspense>
    </AppShell>
  );
}
