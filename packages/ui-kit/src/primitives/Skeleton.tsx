import * as React from 'react';
import { cn } from '../lib/cn';

const PULSE_CLASS = 'bg-paper-3 animate-pulse motion-reduce:animate-none';

export interface SkeletonProps extends React.HTMLAttributes<HTMLDivElement> {
  label?: string | undefined;
}

export interface SkeletonLineProps extends React.HTMLAttributes<HTMLDivElement> {
  lines?: number | undefined;
  label?: string | undefined;
}

export interface SkeletonCardProps extends React.HTMLAttributes<HTMLDivElement> {
  lines?: number | undefined;
  label?: string | undefined;
}

export interface SkeletonTableRowProps extends React.HTMLAttributes<HTMLTableRowElement> {
  columns?: number | undefined;
  label?: string | undefined;
}

export interface SkeletonControlProps extends React.HTMLAttributes<HTMLDivElement> {
  size?: 'sm' | 'md' | 'lg' | undefined;
  label?: string | undefined;
}

const CONTROL_HEIGHT_CLASS: Record<'sm' | 'md' | 'lg', string> = {
  sm: 'h-[var(--control-h-sm)]',
  md: 'h-[var(--control-h)]',
  lg: 'h-[var(--hit-min)]',
};

export function Skeleton({ label, className, ...rest }: SkeletonProps): React.ReactElement {
  return (
    <div
      role="status"
      aria-busy="true"
      className={cn('rounded-[var(--radius-md)]', PULSE_CLASS, className)}
      {...rest}
    >
      {label ? <span className="sr-only">{label}</span> : null}
    </div>
  );
}

export function SkeletonLine({
  lines = 1,
  label,
  className,
  ...rest
}: SkeletonLineProps): React.ReactElement {
  const count = Math.max(1, lines);

  return (
    <div role="status" aria-busy="true" className={cn('flex flex-col gap-2', className)} {...rest}>
      {label ? <span className="sr-only">{label}</span> : null}
      {Array.from({ length: count }, (_, index) => (
        <span
          key={index}
          aria-hidden="true"
          className={cn(
            'block h-3.5 rounded-[var(--radius-sm)]',
            PULSE_CLASS,
            count > 1 && index === count - 1 ? 'w-3/4' : 'w-full',
          )}
        />
      ))}
    </div>
  );
}

export function SkeletonCard({
  lines = 3,
  label,
  className,
  ...rest
}: SkeletonCardProps): React.ReactElement {
  const count = Math.max(1, lines);

  return (
    <div
      role="status"
      aria-busy="true"
      className={cn(
        'flex flex-col gap-3 rounded-[var(--radius-lg)] border border-card-edge bg-paper-2 p-4',
        className,
      )}
      {...rest}
    >
      {label ? <span className="sr-only">{label}</span> : null}
      <span
        aria-hidden="true"
        className={cn('block h-4 w-1/3 rounded-[var(--radius-sm)]', PULSE_CLASS)}
      />
      <div className="flex flex-col gap-2">
        {Array.from({ length: count }, (_, index) => (
          <span
            key={index}
            aria-hidden="true"
            className={cn(
              'block h-3.5 rounded-[var(--radius-sm)]',
              PULSE_CLASS,
              count > 1 && index === count - 1 ? 'w-2/3' : 'w-full',
            )}
          />
        ))}
      </div>
    </div>
  );
}

export function SkeletonTableRow({
  columns = 4,
  label,
  className,
  ...rest
}: SkeletonTableRowProps): React.ReactElement {
  const count = Math.max(1, columns);

  return (
    <tr
      role="status"
      aria-busy="true"
      className={cn('border-b border-border-subtle', className)}
      {...rest}
    >
      {Array.from({ length: count }, (_, index) => (
        <td key={index} className="px-3 py-2.5">
          {index === 0 && label ? <span className="sr-only">{label}</span> : null}
          <span
            aria-hidden="true"
            className={cn('block h-3.5 w-full rounded-[var(--radius-sm)]', PULSE_CLASS)}
          />
        </td>
      ))}
    </tr>
  );
}

export function SkeletonControl({
  size = 'md',
  label,
  className,
  ...rest
}: SkeletonControlProps): React.ReactElement {
  return (
    <div
      role="status"
      aria-busy="true"
      className={cn('w-full rounded-[var(--radius-md)]', CONTROL_HEIGHT_CLASS[size], PULSE_CLASS, className)}
      {...rest}
    >
      {label ? <span className="sr-only">{label}</span> : null}
    </div>
  );
}
