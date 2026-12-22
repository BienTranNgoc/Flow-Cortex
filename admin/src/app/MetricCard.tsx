import type { ReactNode } from 'react';

interface MetricCardProps {
  readonly label: string;
  readonly value: ReactNode;
  readonly hint?: string;
  readonly badge?: ReactNode;
}

/** One tile in the dashboard's metric grid. Loading state uses the literal
 *  dash; call sites pass the actual number, or a fallback. */
export function MetricCard({ label, value, hint, badge }: Readonly<MetricCardProps>) {
  return (
    <article className="cortex-admin-metric-card">
      <div className="cortex-admin-metric-card__heading">
        <span>{label}</span>
        {badge}
      </div>
      <strong>{value}</strong>
      {hint && <small>{hint}</small>}
    </article>
  );
}
