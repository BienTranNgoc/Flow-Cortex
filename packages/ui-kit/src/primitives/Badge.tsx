import * as React from 'react';
import { cva, type VariantProps } from 'class-variance-authority';
import { cn } from '../lib/cn';

export type BadgeTone = 'neutral' | 'primary' | 'ok' | 'warn' | 'err' | 'info';

export const badgeVariants = cva(
  'inline-flex items-center gap-1.5 rounded-[var(--radius-sm)] border px-2 py-0.5 text-[length:var(--fs-xs)] font-medium leading-tight whitespace-nowrap',
  {
    variants: {
      tone: {
        neutral: 'bg-paper-3 text-ink-3 border-border-subtle',
        primary: 'bg-primary-soft text-primary-ink border-transparent',
        ok: 'bg-green-soft text-green border-transparent',
        warn: 'bg-warning-soft text-warning border-transparent',
        err: 'bg-red-soft text-red border-transparent',
        info: 'bg-blue-soft text-blue border-transparent',
      },
    },
    defaultVariants: {
      tone: 'neutral',
    },
  },
);

const DOT_TONE_CLASS: Record<BadgeTone, string> = {
  neutral: 'bg-ink-4',
  primary: 'bg-primary',
  ok: 'bg-green',
  warn: 'bg-warning',
  err: 'bg-red',
  info: 'bg-blue',
};

export interface BadgeProps
  extends Omit<React.HTMLAttributes<HTMLSpanElement>, 'children'>,
    VariantProps<typeof badgeVariants> {
  dot?: boolean | undefined;
  icon?: React.ReactNode;
  children: React.ReactNode;
}

export type StatusPillProps = BadgeProps;

export function Badge({
  tone,
  dot = false,
  icon,
  className,
  children,
  ...rest
}: BadgeProps): React.ReactElement {
  const resolvedTone: BadgeTone = tone ?? 'neutral';

  return (
    <span className={cn(badgeVariants({ tone: resolvedTone }), className)} {...rest}>
      {dot ? (
        <span
          aria-hidden="true"
          data-slot="dot"
          className={cn('h-1.5 w-1.5 shrink-0 rounded-full', DOT_TONE_CLASS[resolvedTone])}
        />
      ) : null}
      {icon !== undefined && icon !== null && icon !== false ? (
        <span aria-hidden="true" className="inline-flex shrink-0 items-center">
          {icon}
        </span>
      ) : null}
      {children}
    </span>
  );
}

export function StatusPill({
  dot = true,
  className,
  ...rest
}: StatusPillProps): React.ReactElement {
  return <Badge dot={dot} className={cn('rounded-[var(--radius-full)] px-2.5', className)} {...rest} />;
}
