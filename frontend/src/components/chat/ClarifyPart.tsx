"use client";

import { HelpCircle, ArrowRight } from "lucide-react";

interface ClarifyPartProps {
  question: string;
  options: string[];
  onSelect: (option: string) => void;
}

export function ClarifyPart({ question, options, onSelect }: ClarifyPartProps) {
  if (!options || options.length === 0) return null;

  return (
    <div className="my-2 rounded-lg border border-primary/20 bg-primary/5 px-3 py-2.5">
      <div className="flex items-start gap-2 mb-2">
        <HelpCircle className="h-3.5 w-3.5 text-primary shrink-0 mt-0.5" />
        <span className="text-xs font-medium text-foreground/80">{question}</span>
      </div>
      <div className="flex flex-wrap gap-1.5">
        {options.map((opt) => (
          <button
            key={opt}
            type="button"
            onClick={() => onSelect(opt)}
            className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-lg text-xs
              bg-background border border-primary/30 text-primary
              hover:bg-primary/10 hover:border-primary/50
              active:scale-[0.97] transition-all duration-150"
          >
            <span>{opt}</span>
            <ArrowRight className="h-3 w-3 opacity-50" />
          </button>
        ))}
      </div>
    </div>
  );
}
