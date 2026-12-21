import { useId } from 'react';
import './barSeries.css';

export interface BarPoint {
  /** ISO calendar day `YYYY-MM-DD`. */
  day: string;
  runs: number;
  /** When present, drawn over the bar as the part of `runs` that failed. */
  failed?: number | undefined;
}

interface BarSeriesProps {
  points: readonly BarPoint[];
  /** The accessible name of the chart, stating the period total. */
  label: string;
  /** Names of the text table's columns; the failed column appears only when `failed` is given. */
  headers: { day: string; runs: string; failed: string };
  /** Formats a day cell of the text table. */
  formatDay: (day: string) => string;
  axes?: { formatCount: (count: number) => string; formatDay: (day: string) => string };
}

const WIDTH = 600;
const HEIGHT = 120;
const GAP = 2;

/**
 * Daily bars drawn as inline SVG, scaled to the series maximum. The picture is one image for
 * assistive technology; every number is also in a visually hidden table right after it.
 */
export function BarSeries({ points, label, headers, formatDay, axes }: Readonly<BarSeriesProps>) {
  const tableId = useId();
  const max = Math.max(1, ...points.map((point) => point.runs));
  const slot = points.length > 0 ? WIDTH / points.length : WIDTH;
  const barWidth = Math.max(1, slot - GAP);
  const showFailed = points.some((point) => point.failed !== undefined);
  const magnitude = 10 ** Math.max(0, Math.floor(Math.log10(max / 3)));
  const tick = Math.ceil(max / (3 * magnitude)) * magnitude;
  const scale = axes ? tick * 3 : max;
  const heightOf = (count: number) => (count / scale) * HEIGHT;
  const ticks = [3, 2, 1, 0];
  const labelEvery = Math.ceil(points.length / 8);

  return (
    <figure className={axes ? 'bar-series bar-series--axes' : 'bar-series'}>
      {axes && (
        <div className="bar-series__ticks" aria-hidden="true">
          {ticks.map((index) => (
            <span key={index}>{axes.formatCount(index * tick)}</span>
          ))}
        </div>
      )}
      <svg
        className="bar-series__chart"
        viewBox={`0 0 ${WIDTH} ${HEIGHT}`}
        preserveAspectRatio="none"
        role="img"
        aria-label={label}
        aria-describedby={tableId}
      >
        {axes &&
          ticks.map((index) => (
            <line
              key={index}
              className="bar-series__gridline"
              x1="0"
              x2={WIDTH}
              y1={HEIGHT - (index * HEIGHT) / 3}
              y2={HEIGHT - (index * HEIGHT) / 3}
              vectorEffect="non-scaling-stroke"
            />
          ))}
        {points.map((point, index) => {
          const width = axes ? slot * 0.58 : barWidth;
          const x = index * slot + (slot - width) / 2;
          const runsHeight = heightOf(point.runs);
          const failedHeight = heightOf(Math.min(point.failed ?? 0, point.runs));
          return (
            <g key={point.day}>
              <title>{`${formatDay(point.day)}: ${point.runs}`}</title>
              {point.runs > 0 && (
                <rect
                  className="bar-series__runs"
                  x={x}
                  y={HEIGHT - runsHeight}
                  width={width}
                  height={runsHeight}
                  rx={axes ? 2 : undefined}
                />
              )}
              {failedHeight > 0 && (
                <rect
                  className="bar-series__failed"
                  x={x}
                  y={HEIGHT - failedHeight}
                  width={width}
                  height={failedHeight}
                />
              )}
            </g>
          );
        })}
      </svg>
      {axes && (
        <div
          className="bar-series__days"
          aria-hidden="true"
          style={{ gridTemplateColumns: `repeat(${Math.max(1, points.length)}, minmax(0, 1fr))` }}
        >
          {points.map((point, index) => (
            <span key={point.day}>{index % labelEvery === 0 ? axes.formatDay(point.day) : ''}</span>
          ))}
        </div>
      )}
      <table id={tableId} className="cortex-admin-visually-hidden">
        <caption>{label}</caption>
        <thead>
          <tr>
            <th scope="col">{headers.day}</th>
            <th scope="col">{headers.runs}</th>
            {showFailed && <th scope="col">{headers.failed}</th>}
          </tr>
        </thead>
        <tbody>
          {points.map((point) => (
            <tr key={point.day}>
              <th scope="row">{formatDay(point.day)}</th>
              <td>{point.runs}</td>
              {showFailed && <td>{point.failed ?? 0}</td>}
            </tr>
          ))}
        </tbody>
      </table>
    </figure>
  );
}
