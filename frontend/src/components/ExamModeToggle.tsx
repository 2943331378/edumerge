"use client";

import { useState } from "react";
import { cn } from "@/lib/utils";
import { GraduationCap, BookOpen, ChevronDown, CheckIcon } from "lucide-react";

const EXAM_TRACKS = [
  { value: "KAOYAN_ZHUANYE", label: "考研专业课" },
  { value: "KAOGONG_GONGJI", label: "考公公基" },
  { value: "KAOGONG_XINGCE", label: "考公行测" },
  { value: "KAOGONG_SHENLUN", label: "考公申论" },
  { value: "KAOYAN_ZHENGZHI", label: "考研政治" },
  { value: "KAOYAN_ENGLISH", label: "考研英语" },
  { value: "KAOYAN_MATH", label: "考研数学" },
  { value: "CUSTOM", label: "自定义考试" },
];

interface ExamModeToggleProps {
  studyMode: string;
  examTrack: string | null;
  onModeChange: (mode: string) => void;
  onTrackChange: (track: string) => void;
  minimal?: boolean;
}

/**
 * 应试模式切换器 — UNDERSTAND ↔ EXAM + 赛道选择
 */
export function ExamModeToggle({
  studyMode,
  examTrack,
  onModeChange,
  onTrackChange,
  minimal = false,
}: ExamModeToggleProps) {
  const [open, setOpen] = useState(false);
  const isExam = studyMode === "EXAM";

  const trigger = (
    <button
      type="button"
      onClick={() => setOpen(!open)}
      onBlur={() => setTimeout(() => setOpen(false), 200)}
      className={cn(
        "shrink-0 flex items-center justify-center rounded transition-all",
        minimal
          ? cn(
              "min-w-[44px] min-h-[44px]",
              isExam ? "text-amber-500 hover:bg-amber-500/10" : "text-muted-foreground hover:text-foreground hover:bg-accent/50"
            )
          : cn(
              "gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium border",
              isExam
                ? "border-amber-200 dark:border-amber-500/20 bg-amber-50 dark:bg-amber-950/20 text-amber-700 dark:text-amber-400"
                : "border-border bg-background text-muted-foreground hover:text-foreground"
            )
      )}
      title={isExam ? `应试模式 · ${getTrackLabel(examTrack)}` : "理解模式"}
    >
      {isExam ? (
        <GraduationCap className={cn(minimal ? "h-4 w-4" : "h-3.5 w-3.5")} />
      ) : (
        <BookOpen className={minimal ? "h-3.5 w-3.5" : "h-3.5 w-3.5"} />
      )}
      {!minimal && (
        <>
          <span>{isExam ? getTrackLabel(examTrack) : "理解模式"}</span>
          <ChevronDown className="h-3 w-3 opacity-50" />
        </>
      )}
    </button>
  );

  if (!open) return trigger;

  return (
    <div className="relative shrink-0">
      {trigger}
      <div
        className="absolute top-full left-0 mt-1 w-48 bg-popover border border-border rounded-lg shadow-lg p-1.5 z-50"
        onMouseDown={(e) => e.preventDefault()}
      >
        <p className="text-[11px] text-muted-foreground px-2 pt-1 pb-1.5">学习模式</p>
        <div className="flex rounded-md bg-muted p-0.5">
          <button
            onMouseDown={() => { onModeChange("UNDERSTAND"); setOpen(false); }}
            className={cn(
              "flex-1 py-1 text-xs rounded-sm font-medium transition-colors",
              !isExam ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground"
            )}
          >
            理解
          </button>
          <button
            onMouseDown={() => { onModeChange("EXAM"); }}
            className={cn(
              "flex-1 py-1 text-xs rounded-sm font-medium transition-colors",
              isExam ? "bg-background text-amber-600 shadow-sm" : "text-muted-foreground hover:text-foreground"
            )}
          >
            应试
          </button>
        </div>
        {isExam && (
          <>
            <p className="text-[11px] text-muted-foreground px-2 pt-2 pb-1">考试赛道</p>
            <div className="max-h-40 overflow-y-auto space-y-0.5">
              {EXAM_TRACKS.map((track) => (
                <button
                  key={track.value}
                  onMouseDown={() => { onTrackChange(track.value); setOpen(false); }}
                  className={cn(
                    "w-full text-left px-2 py-1.5 text-xs rounded-md transition-colors flex items-center gap-1.5",
                    examTrack === track.value
                      ? "bg-amber-500/10 text-amber-600 font-medium"
                      : "hover:bg-accent text-foreground"
                  )}
                >
                  {examTrack === track.value && <CheckIcon className="h-3 w-3 shrink-0" />}
                  <span className={examTrack !== track.value ? "pl-[18px]" : ""}>{track.label}</span>
                </button>
              ))}
            </div>
          </>
        )}
      </div>
    </div>
  );
}

/** 获取 track 的中文标签 */
export function getTrackLabel(track: string | null): string {
  return EXAM_TRACKS.find((t) => t.value === track)?.label || "自定义考试";
}
