const variants = {
  green: "bg-accent-positive/10 text-accent-positive",
  yellow: "bg-accent-warning/10 text-accent-warning",
  red: "bg-accent-negative/10 text-accent-negative",
  slate: "bg-muted text-muted-foreground",
  brand: "bg-primary/10 text-primary",
} as const;

interface StatusBadgeProps {
  variant: keyof typeof variants;
  children: React.ReactNode;
}

export function StatusBadge({ variant, children }: StatusBadgeProps) {
  return (
    <span
      className={`inline-flex items-center rounded-[6px] px-2 py-0.5 text-[11px] font-medium ${variants[variant]}`}
    >
      {children}
    </span>
  );
}
