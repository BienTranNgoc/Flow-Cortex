import { StatusPill, type StatusTone } from '../../app/StatusPill';

export interface DonutSlice {
  readonly key: string;
  readonly label: string;
  readonly value: number;
  readonly tone: StatusTone;
}

interface DashboardDonutProps {
  readonly slices: readonly DonutSlice[];
  readonly total: number;
  readonly successRateLabel: string;
  readonly chartLabel: string;
  readonly formatValue: (value: number) => string;
  readonly rate: string | undefined;
}

const RADIUS = 52;
const CIRCUMFERENCE = 2 * Math.PI * RADIUS;

const TONE_CLASS: Record<DonutSlice['tone'], string> = {
  success: 'dashboard-donut__arc--success',
  error: 'dashboard-donut__arc--error',
  info: 'dashboard-donut__arc--info',
  warning: 'dashboard-donut__arc--warning',
  muted: 'dashboard-donut__arc--muted',
};

/** Flat SVG donut chart (no gradients) showing run status distribution and center success rate. */
export function DashboardDonut({
  slices,
  total,
  successRateLabel,
  chartLabel,
  formatValue,
  rate,
}: Readonly<DashboardDonutProps>) {
  let offset = 0;

  return (
    <div className="dashboard-donut">
      <div className="dashboard-donut__ring">
        <svg viewBox="0 0 140 140" role="img" aria-label={chartLabel}>
          <circle
            className="dashboard-donut__track"
            cx="70"
            cy="70"
            r={RADIUS}
            fill="none"
            strokeWidth="16"
          />
          {total > 0 &&
            slices.map((slice) => {
              if (slice.value <= 0) return null;
              const length = (slice.value / total) * CIRCUMFERENCE;
              const dashOffset = -offset;
              offset += length;
              return (
                <circle
                  key={slice.key}
                  className={`dashboard-donut__arc ${TONE_CLASS[slice.tone]}`}
                  cx="70"
                  cy="70"
                  r={RADIUS}
                  fill="none"
                  strokeWidth="16"
                  strokeDasharray={`${length} ${CIRCUMFERENCE}`}
                  strokeDashoffset={dashOffset}
                  transform="rotate(-90 70 70)"
                />
              );
            })}
        </svg>
        <div className="dashboard-donut__center">
          <strong>{rate ?? '—'}</strong>
          <span>{successRateLabel}</span>
        </div>
      </div>

      <ul className="dashboard-donut__legend">
        {slices.map((slice) => (
          <li key={slice.key} className="dashboard-donut__legend-row">
            <StatusPill tone={slice.tone} label={slice.label} dot />
            <strong>{formatValue(slice.value)}</strong>
          </li>
        ))}
      </ul>
    </div>
  );
}
