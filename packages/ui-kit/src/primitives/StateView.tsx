import * as React from 'react';
import { cn } from '../lib/cn';
import { Button } from './Button';

export interface EmptyStateProps extends Omit<React.HTMLAttributes<HTMLDivElement>, 'title'> {
  title: React.ReactNode;
  description?: React.ReactNode;
  illustration?: React.ReactNode;
  action?: React.ReactNode;
}

export interface ErrorStateProps extends Omit<React.HTMLAttributes<HTMLDivElement>, 'title'> {
  title: React.ReactNode;
  message?: React.ReactNode;
  retryLabel?: string | undefined;
  onRetry?: (() => void) | undefined;
  action?: React.ReactNode;
  icon?: React.ReactNode;
}

export function EmptyState({
  title,
  description,
  illustration,
  action,
  className,
  ...rest
}: EmptyStateProps): React.ReactElement {
  return (
    <div
      className={cn(
        'flex flex-col items-center justify-center gap-3 rounded-[var(--radius-lg)] border border-card-edge bg-paper-2 px-6 py-10 text-center text-ink',
        className,
      )}
      {...rest}
    >
      {illustration !== undefined && illustration !== null && illustration !== false ? (
        <div aria-hidden="true" className="text-ink-4">
          {illustration}
        </div>
      ) : null}
      <h3 className="text-[length:var(--fs-base)] font-semibold text-ink">{title}</h3>
      {description !== undefined && description !== null && description !== false ? (
        <p className="max-w-[48ch] text-[length:var(--fs-sm)] text-ink-4">{description}</p>
      ) : null}
      {action !== undefined && action !== null && action !== false ? (
        <div className="mt-1">{action}</div>
      ) : null}
    </div>
  );
}

export function ErrorState({
  title,
  message,
  retryLabel,
  onRetry,
  action,
  icon,
  className,
  ...rest
}: ErrorStateProps): React.ReactElement {
  return (
    <div
      role="alert"
      className={cn(
        'flex flex-col items-center justify-center gap-2.5 rounded-[var(--radius-lg)] border border-red-strong bg-red-soft px-6 py-6 text-center text-red',
        className,
      )}
      {...rest}
    >
      {icon !== undefined && icon !== null && icon !== false ? (
        <div aria-hidden="true" className="text-red">
          {icon}
        </div>
      ) : null}
      <h3 className="text-[length:var(--fs-base)] font-semibold text-red">{title}</h3>
      {message !== undefined && message !== null && message !== false ? (
        <p className="max-w-[54ch] text-[length:var(--fs-sm)] text-red">{message}</p>
      ) : null}
      {action !== undefined && action !== null && action !== false ? (
        <div className="mt-1">{action}</div>
      ) : onRetry !== undefined && retryLabel !== undefined ? (
        <div className="mt-1">
          <Button type="button" variant="secondary" size="sm" onClick={onRetry}>
            {retryLabel}
          </Button>
        </div>
      ) : null}
    </div>
  );
}
