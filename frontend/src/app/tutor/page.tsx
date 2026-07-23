"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { useAuth } from "@/lib/auth-context";
import { TutorWorkspace } from "@/components/chat/TutorWorkspace";
import { Loader2 } from "lucide-react";

interface TutorContext {
  docUuid: string | null;
  docId: number | null;
  activityType: string | null;
  contextHint: string | null;
  docName: string | null;
  tutorMode?: string;
}

export default function TutorPage() {
  const auth = useAuth();
  const router = useRouter();
  const [ctx, setCtx] = useState<TutorContext | null>(null);

  useEffect(() => {
    if (!auth.loading && !auth.token) {
      router.replace("/login");
      return;
    }
    try {
      const raw = sessionStorage.getItem("edumerge_tutor_context");
      if (raw) setCtx(JSON.parse(raw));
    } catch { /* ignore */ }
  }, [auth.loading, auth.token, router]);

  if (auth.loading || !auth.token) {
    return (
      <div className="flex h-full items-center justify-center">
        <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
      </div>
    );
  }

  return (
    <div className="h-full">
      <TutorWorkspace
        mode="full"
        open={true}
        onClose={() => router.push("/")}
        onTogglePin={() => {}}
        pinned={false}
        docUuid={ctx?.docUuid ?? null}
        docId={ctx?.docId ?? null}
        activityType={ctx?.activityType ?? null}
        contextHint={ctx?.contextHint ?? null}
        docName={ctx?.docName ?? null}
        tutorMode={ctx?.tutorMode}
      />
    </div>
  );
}
