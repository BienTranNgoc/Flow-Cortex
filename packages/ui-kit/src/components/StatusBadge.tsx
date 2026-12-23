import type { ReactNode } from 'react';
import { cn } from '../lib/cn';
import './StatusBadge.css';

export type StatusTone = 'neutral' | 'info' | 'warning' | 'success' | 'danger';

export interface StatusBadgeProps {
  readonly tone?: StatusTone | undefined;
  readonly icon?: ReactNode;
  /** Shows a pulsing dot in place of the icon, for something still going on. */
  readonly pulse?: boolean | undefined;
  /** The status in words; the colour never stands alone. */
  readonly children: ReactNode;
  readonly className?: string | undefined;
}

export function StatusBadge({
  tone = 'neutral',
  icon,
  pulse = false,
  children,
  className,
}: Readonly<StatusBadgeProps>) {
  const mark = pulse ? <span className="fc-badge__dot" /> : icon;
  return (
    <span className={cn('fc-badge', `fc-badge--${tone}`, className)}>
      {mark && (
        <span className="fc-badge__mark" aria-hidden="true">
          {mark}
        </span>
      )}
      {children}
    </span>
  );
}
