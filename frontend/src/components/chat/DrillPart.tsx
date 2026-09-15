"use client";

import { useState, useMemo } from "react";
import { CheckCircle2, XCircle, Lightbulb, RotateCcw, Send } from "lucide-react";
import { cn } from "@/lib/utils";

interface DrillQuizItem {
  id: number;
  quizType: string;
  options?: string[];
  question?: string;
  answer?: string;
  explanation?: string;
}

import { MathText } from "@/components/MathText";

export function DrillPart({ type, items }: { type: "quiz" | "flashcard"; items: DrillQuizItem[] }) {
  const [answers, setAnswers] = useState<Record<number, string>>({});
  const [revealed, setRevealed] = useState<Record<number, boolean>>({});
  const [submitted, setSubmitted] = useState(false);

  // Count answerable items (skip items with no options for MCQ, etc.)
  const answerable = useMemo(() => {
    if (type !== "quiz") return items.length;
    return items.filter((q) => {
      const opts = q.options || [];
      return opts.length > 0;
    }).length;
  }, [items, type]);

  const answered = useMemo(() => Object.keys(answers).length, [answers]);

  const score = useMemo(() => {
    if (!submitted || type !== "quiz") return null;
    let correct = 0;
    for (const item of items) {
      const userAnswer = answers[item.id]?.trim();
      if (isMulti(item.quizType)) {
        if (isMultiCorrect(item, userAnswer)) correct++;
      } else {
        const opts = item.options || [];
        const answer = opts[0];
        if (userAnswer && answer && userAnswer === answer.trim()) correct++;
      }
    }
    return { correct, total: items.length };
  }, [submitted, answers, items, type]);

  const handleSelect = (quizId: number, option: string) => {
    if (submitted) return;
    setAnswers((prev) => ({ ...prev, [quizId]: option }));
  };

  const handleTextChange = (quizId: number, text: string) => {
    if (submitted) return;
    setAnswers((prev) => ({ ...prev, [quizId]: text }));
  };

  const handleFlip = (cardId: number) => {
    setRevealed((prev) => ({ ...prev, [cardId]: !prev[cardId] }));
  };

  const handleSubmit = () => {
    setSubmitted(true);
  };

  const handleReset = () => {
    setAnswers({});
    setRevealed({});
    setSubmitted(false);
  };

  const isFillIn = (quizType?: string) => {
    return quizType === "FILL_IN" || quizType === "SHORT_ANSWER" || quizType === "FILL_BLANK";
  };
  const isJudge = (quizType?: string) => quizType === "JUDGE";
  const isMulti = (quizType?: string) => quizType === "MULTI";
  const hasOptions = (opts?: string[]) => opts && opts.length >= 2;

  // Multi-select toggle
  const handleMultiToggle = (quizId: number, option: string) => {
    if (submitted) return;
    setAnswers((prev) => {
      const current = prev[quizId] || "";
      const selected = current ? current.split(",") : [];
      const idx = selected.indexOf(option);
      if (idx >= 0) selected.splice(idx, 1);
      else selected.push(option);
      return { ...prev, [quizId]: selected.join(",") };
    });
  };

  const isMultiCorrect = (quiz: DrillQuizItem, userAnswer?: string) => {
    const correct = (quiz.options?.[0] || "").split(",").map((s: string) => s.trim()).sort();
    const user = (userAnswer || "").split(",").map((s: string) => s.trim()).filter(Boolean).sort();
    if (correct.length !== user.length) return false;
    return correct.every((c: string) => user.includes(c));
  };

  if (type === "flashcard") {
    return (
      <div className="my-3 space-y-2">
        <p className="text-[11px] font-medium text-muted-foreground/60">📇 内嵌闪卡 ({items.length} 张)</p>
        {items.map((item) => {
          const card = item;
          const isRevealed = revealed[card.id];
          return (
            <div
              key={card.id}
              onClick={() => handleFlip(card.id)}
              className={cn(
                "rounded-lg border p-3 cursor-pointer transition-all duration-200 select-none",
                isRevealed
                  ? "border-emerald-200 bg-emerald-50/50 dark:border-emerald-800 dark:bg-emerald-950/20"
                  : "border-border bg-card hover:border-primary/30 hover:bg-muted/20"
              )}
            >
              <p className="text-xs font-medium"><MathText text={card.question} /></p>
              {isRevealed && (
                <>
                  <div className="mt-2 h-px bg-emerald-200 dark:bg-emerald-800" />
                  <p className="mt-2 text-xs text-emerald-700 dark:text-emerald-400"><MathText text={card.answer} /></p>
                  {card.explanation && (
                    <p className="mt-1.5 text-[11px] text-muted-foreground/60 flex items-start gap-1">
                      <Lightbulb className="h-3 w-3 shrink-0 mt-0.5" />
                      <MathText text={card.explanation} />
                    </p>
                  )}
                </>
              )}
            </div>
          );
        })}
      </div>
    );
  }

  return (
    <div className="my-3 space-y-2">
      <div className="flex items-center justify-between sticky top-0 z-10 bg-background/80 backdrop-blur-sm py-1.5 -mx-1 px-1 rounded-lg">
        <p className="text-[11px] font-medium text-muted-foreground/60">
          📝 内嵌测验 ({items.length} 题{!submitted ? ` · 已答 ${answered}` : ""})
        </p>
        {!submitted ? (
          <button
            onClick={handleSubmit}
            disabled={answered === 0}
            className="inline-flex items-center gap-1 text-[11px] px-3 py-1.5 rounded-lg bg-primary text-primary-foreground hover:opacity-90 disabled:opacity-30 transition-opacity"
          >
            <Send className="h-3 w-3" />
            提交 ({answered}/{items.length})
          </button>
        ) : (
          <div className="flex items-center gap-2">
            {score && (
              <span className={cn(
                "text-xs font-medium",
                score.correct >= score.total * 0.8 ? "text-emerald-600" : score.correct >= score.total * 0.5 ? "text-amber-600" : "text-red-600"
              )}>
                {score.correct}/{score.total} 正确
              </span>
            )}
            <button
              onClick={handleReset}
              className="inline-flex items-center gap-1 text-[11px] text-muted-foreground hover:text-foreground transition-colors"
            >
              <RotateCcw className="h-3 w-3" />
              重做
            </button>
          </div>
        )}
      </div>
      {items.map((item, idx) => {
        const quiz = item;
        const options = quiz.options || [];
        const quizType = quiz.quizType || "MCQ";
        const selected = answers[quiz.id];
        const correctAnswer = options[0]; // backend convention: first option = correct
        const isFill = isFillIn(quizType);

        return (
          <div key={quiz.id} className="rounded-lg border border-border bg-card overflow-hidden">
            <div className="px-3 py-2 text-xs font-medium border-b border-border/50 flex items-start gap-1.5">
              <span className="text-muted-foreground/40 shrink-0">{idx + 1}.</span>
              <span className="flex-1"><MathText text={quiz.question} /></span>
              <span className="text-[10px] text-muted-foreground/40 shrink-0 uppercase">{quizType}</span>
            </div>
            <div className="p-2">
              {/* Fill-in / Short Answer: text input */}
              {isFill ? (
                <div className="space-y-1.5">
                  <input
                    type="text"
                    value={selected || ""}
                    onChange={(e) => handleTextChange(quiz.id, e.target.value)}
                    onKeyDown={(e) => { if (e.key === "Enter" && !submitted) handleSubmit(); }}
                    disabled={submitted}
                    placeholder="输入你的答案..."
                    className="w-full text-xs px-2.5 py-2 rounded-md border border-border bg-background outline-none focus:border-primary/40 focus:ring-1 focus:ring-primary/20 transition-colors disabled:opacity-60"
                    autoComplete="off"
                  />
                  {submitted && (
                    <div className={cn(
                      "flex items-center gap-1.5 text-[11px] px-2 py-1 rounded-md",
                      selected?.trim() === correctAnswer?.trim()
                        ? "text-emerald-700 bg-emerald-50 dark:text-emerald-400 dark:bg-emerald-950/30"
                        : "text-red-700 bg-red-50 dark:text-red-400 dark:bg-red-950/30"
                    )}>
                      {selected?.trim() === correctAnswer?.trim()
                        ? <CheckCircle2 className="h-3 w-3 text-emerald-500 shrink-0" />
                        : <XCircle className="h-3 w-3 text-red-500 shrink-0" />
                      }
                      <span>正确答案：{correctAnswer ? <MathText text={correctAnswer} /> : "（无）"}</span>
                      {selected && selected.trim() !== correctAnswer?.trim() && (
                        <span className="text-red-400/70">，你的答案：{selected}</span>
                      )}
                    </div>
                  )}
                </div>
              ) : isJudge(quizType) ? (
                /* Judge: true/false toggle */
                <div className="flex gap-2">
                  {["正确", "错误"].map((label) => {
                    const isSelected = selected === label;
                    const isCorrect = label === correctAnswer;
                    const showResult = submitted;
                    return (
                      <button
                        key={label}
                        type="button"
                        onClick={() => handleSelect(quiz.id, label)}
                        disabled={submitted}
                        className={cn(
                          "flex-1 py-2 rounded-md text-xs font-medium transition-colors",
                          !submitted && "border border-border hover:border-primary/30 hover:bg-muted/20",
                          isSelected && !showResult && "bg-primary/10 text-primary border-primary/30 ring-1 ring-primary/20",
                          showResult && isCorrect && "bg-emerald-50 text-emerald-700 border-emerald-300 dark:bg-emerald-950/30 dark:text-emerald-400",
                          showResult && isSelected && !isCorrect && "bg-red-50 text-red-700 border-red-300 dark:bg-red-950/30 dark:text-red-400",
                        )}
                      >
                        {showResult && isCorrect && <CheckCircle2 className="inline h-3 w-3 mr-1 text-emerald-500" />}
                        {showResult && isSelected && !isCorrect && <XCircle className="inline h-3 w-3 mr-1 text-red-500" />}
                        {label}
                      </button>
                    );
                  })}
                </div>
              ) : isMulti(quizType) ? (
                /* Multi-select: checkboxes */
                <div className="space-y-0.5">
                  {/* eslint-disable-next-line @typescript-eslint/no-explicit-any */}
                  {options.map((opt: string, oi: number) => {
                    const correctAnswers = (correctAnswer || "").split(",").map((s: string) => s.trim());
                    const selectedAnswers = (selected || "").split(",").map((s: string) => s.trim()).filter(Boolean);
                    const isSelected = selectedAnswers.includes(opt);
                    const isCorrect = correctAnswers.includes(opt);
                    const showResult = submitted;
                    return (
                      <button
                        key={oi}
                        type="button"
                        onClick={() => handleMultiToggle(quiz.id, opt)}
                        disabled={submitted}
                        className={cn(
                          "w-full text-left px-2.5 py-1.5 rounded-md text-xs transition-colors",
                          !submitted && "hover:bg-muted/50",
                          isSelected && !showResult && "bg-primary/10 text-primary ring-1 ring-primary/20",
                          showResult && isCorrect && "bg-emerald-50 text-emerald-700 dark:bg-emerald-950/30 dark:text-emerald-400",
                          showResult && isSelected && !isCorrect && "bg-red-50 text-red-700 dark:bg-red-950/30 dark:text-red-400",
                        )}
                      >
                        <span className="inline-flex items-center gap-2">
                          {isSelected && !showResult && <span className="h-3.5 w-3.5 rounded border-2 border-primary flex items-center justify-center text-[9px]">✓</span>}
                          {!isSelected && !showResult && <span className="h-3.5 w-3.5 rounded border-2 border-muted-foreground/30" />}
                          {showResult && isCorrect && <CheckCircle2 className="h-3 w-3 text-emerald-500 shrink-0" />}
                          {showResult && isSelected && !isCorrect && <XCircle className="h-3 w-3 text-red-500 shrink-0" />}
                          <span className="text-muted-foreground/40 w-5 text-center">{String.fromCharCode(65 + oi)}</span>
                          <MathText text={opt} />
                        </span>
                      </button>
                    );
                  })}
                </div>
              ) : hasOptions(options) ? (
                /* Multiple Choice: clickable options */
                <div className="space-y-0.5">
                  {/* eslint-disable-next-line @typescript-eslint/no-explicit-any */}
                  {options.map((opt: string, oi: number) => {
                    const isCorrect = oi === 0;
                    const isSelected = selected === opt;
                    const showResult = submitted;

                    return (
                      <button
                        key={oi}
                        type="button"
                        onClick={() => handleSelect(quiz.id, opt)}
                        disabled={submitted}
                        className={cn(
                          "w-full text-left px-2.5 py-1.5 rounded-md text-xs transition-colors",
                          !submitted && "hover:bg-muted/50",
                          showResult && isCorrect && "bg-emerald-50 text-emerald-700 dark:bg-emerald-950/30 dark:text-emerald-400",
                          showResult && isSelected && !isCorrect && "bg-red-50 text-red-700 dark:bg-red-950/30 dark:text-red-400",
                          showResult && isSelected && isCorrect && "bg-emerald-50 text-emerald-700 dark:bg-emerald-950/30 dark:text-emerald-400 ring-1 ring-emerald-300",
                          isSelected && !showResult && "bg-primary/10 text-primary ring-1 ring-primary/20"
                        )}
                      >
                        <span className="inline-flex items-center gap-2">
                          {showResult && isCorrect && <CheckCircle2 className="h-3 w-3 text-emerald-500 shrink-0" />}
                          {showResult && isSelected && !isCorrect && <XCircle className="h-3 w-3 text-red-500 shrink-0" />}
                          <span className="text-muted-foreground/40 w-5 text-center">{String.fromCharCode(65 + oi)}</span>
                          <MathText text={opt} />
                        </span>
                      </button>
                    );
                  })}
                </div>
              ) : (
                /* Single-answer / fallback: text input */
                <div className="space-y-1.5">
                  <input
                    type="text"
                    value={selected || ""}
                    onChange={(e) => handleTextChange(quiz.id, e.target.value)}
                    disabled={submitted}
                    placeholder="输入你的答案..."
                    className="w-full text-xs px-2.5 py-2 rounded-md border border-border bg-background outline-none focus:border-primary/40 focus:ring-1 focus:ring-primary/20 transition-colors disabled:opacity-60"
                    autoComplete="off"
                  />
                </div>
              )}
            </div>
          </div>
        );
      })}
    </div>
  );
}
