import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import {
  axisShare,
  chartTicks,
  pieSlices,
  POINT_LIMIT,
  TICK_FORMAT,
  type ChartData,
  type ChartPoint,
  type Slice,
} from './chartModel';
import './ResultChart.css';
import { ResultTable } from './ResultTable';

const HEIGHT = 280;
const PLOT = { top: 12, bottom: 236, left: 64, right: 16 } as const;
const MIN_WIDTH = 560;
const SLOT = { bar: 14, line: 6 } as const;
const LABEL_WIDTH = 78;
const LABEL_LENGTH = 12;
const PIE = { size: 240, radius: 112 } as const;

const seriesClass = (index: number) => `result-chart__series result-chart__series--${index + 1}`;

const cutLabel = (label: string) => {
  const points = Array.from(label);
  return points.length > LABEL_LENGTH ? `${points.slice(0, LABEL_LENGTH - 1).join('')}…` : label;
};

/**
 * The chart of a step's rows. The picture is named by its title, and the same numbers are one press away as a
 * table, which is what a screen reader or a keyboard user reads.
 */
export function ResultChart({ chart }: Readonly<{ chart: ChartData }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const points = chart.points.slice(0, POINT_LIMIT[chart.type]);
  const name = chart.title
    ? t('workflow.chart.label', { title: chart.title, interpolation: { escapeValue: false } })
    : t('workflow.chart.untitled');

  return (
    <figure className="result-chart">
      {chart.title && <figcaption className="result-chart__title">{chart.title}</figcaption>}
      {chart.type === 'pie' ? (
        <PieChart name={name} slices={pieSlices(points)} />
      ) : (
        <AxisChart name={name} type={chart.type} series={chart.series} points={points} />
      )}
      {points.length < chart.points.length && (
        <p className="result-note">
          {t('workflow.chart.limited', {
            shown: formatNumber(points.length, locale),
            total: formatNumber(chart.points.length, locale),
          })}
        </p>
      )}
      <details className="result-chart__table">
        <summary>{t('workflow.chart.showTable')}</summary>
        <ResultTable rows={chart.rows} columns={chart.columns} />
      </details>
    </figure>
  );
}

interface AxisChartProps {
  readonly name: string;
  readonly type: 'bar' | 'line';
  readonly series: readonly string[];
  readonly points: readonly ChartPoint[];
}

function AxisChart({ name, type, series, points }: Readonly<AxisChartProps>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const slotWidth = SLOT[type] * (type === 'bar' ? series.length + 1 : 1);
  const width = Math.max(MIN_WIDTH, PLOT.left + PLOT.right + points.length * slotWidth);
  const slot = (width - PLOT.left - PLOT.right) / Math.max(1, points.length);
  const ticks = chartTicks(type, points);
  const x = (index: number) => PLOT.left + slot * index;
  const y = (value: number) => PLOT.bottom - axisShare(value, ticks) * (PLOT.bottom - PLOT.top);
  const labelEvery = Math.max(1, Math.ceil(LABEL_WIDTH / slot));
  const pointName = (point: ChartPoint, index: number) =>
    t('workflow.chart.point', {
      label: point.label,
      series: series[index],
      value: formatNumber(point.values[index] ?? 0, locale),
      interpolation: { escapeValue: false },
    });

  return (
    <>
      <div
        role="region"
        aria-label={t('workflow.chart.region')}
        tabIndex={0}
        className="result-chart__scroll"
      >
        <svg
          className="result-chart__svg"
          viewBox={`0 0 ${width} ${HEIGHT}`}
          style={{ minWidth: `${width}px` }}
          role="img"
          aria-label={name}
        >
          {ticks.map((tick) => (
            <g key={tick}>
              <line
                className={tick === 0 ? 'result-chart__zero' : 'result-chart__grid'}
                x1={PLOT.left}
                x2={width - PLOT.right}
                y1={y(tick)}
                y2={y(tick)}
              />
              <text className="result-chart__tick" x={PLOT.left - 8} y={y(tick) + 4} textAnchor="end">
                {formatNumber(tick, locale, TICK_FORMAT)}
              </text>
            </g>
          ))}
          {points.map((point, index) =>
            index % labelEvery === 0 ? (
              <text
                key={index}
                className="result-chart__tick"
                x={x(index) + slot / 2}
                y={PLOT.bottom + 20}
                textAnchor="middle"
              >
                {cutLabel(point.label)}
              </text>
            ) : null,
          )}
          {type === 'bar'
            ? points.map((point, index) =>
                point.values.map((value, at) => {
                  if (value === null) return null;
                  const barWidth = (slot * 0.8) / series.length;
                  return (
                    <rect
                      key={`${index}-${at}`}
                      className={seriesClass(at)}
                      x={x(index) + slot * 0.1 + barWidth * at}
                      y={Math.min(y(value), y(0))}
                      width={barWidth}
                      height={Math.abs(y(value) - y(0))}
                    >
                      <title>{pointName(point, at)}</title>
                    </rect>
                  );
                }),
              )
            : series.map((column, at) => (
                <g key={column} className={seriesClass(at)}>
                  <path
                    className="result-chart__line"
                    d={linePath(points, at, (index) => x(index) + slot / 2, y)}
                  />
                  {points.map((point, index) => {
                    const value = point.values[at] ?? null;
                    return value === null ? null : (
                      <circle key={index} cx={x(index) + slot / 2} cy={y(value)} r={3}>
                        <title>{pointName(point, at)}</title>
                      </circle>
                    );
                  })}
                </g>
              ))}
        </svg>
      </div>
      <ul className="result-chart__legend" aria-label={t('workflow.chart.legend')}>
        {series.map((column, index) => (
          <li key={column}>
            <Swatch className={seriesClass(index)} line={type === 'line'} />
            {column}
          </li>
        ))}
      </ul>
    </>
  );
}

/** One stroke per unbroken stretch of values: a blank cell is a gap, not a zero. */
function linePath(
  points: readonly ChartPoint[],
  series: number,
  x: (index: number) => number,
  y: (value: number) => number,
): string {
  let drawing = false;
  let path = '';
  points.forEach((point, index) => {
    const value = point.values[series] ?? null;
    if (value !== null) {
      path += `${drawing ? 'L' : 'M'}${x(index).toFixed(1)} ${y(value).toFixed(1)}`;
    }
    drawing = value !== null;
  });
  return path;
}

function Swatch({ className, line }: Readonly<{ className: string; line: boolean }>) {
  return (
    <svg className={`result-chart__swatch ${className}`} viewBox="0 0 28 12" aria-hidden="true">
      {line ? (
        <path className="result-chart__line" d="M0 6L28 6" />
      ) : (
        <rect width="28" height="12" rx="2" />
      )}
    </svg>
  );
}

/** Each slice carries the number of its legend row, so colour is never the only link between the two. */
function PieChart({ name, slices }: Readonly<{ name: string; slices: readonly Slice[] }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const centre = PIE.size / 2;
  let turned = 0;
  const drawn = slices.map((slice) => {
    const from = turned;
    turned += slice.share;
    return { ...slice, from };
  });
  const at = (turn: number, radius: number) => {
    const angle = (turn - 0.25) * 2 * Math.PI;
    return [centre + radius * Math.cos(angle), centre + radius * Math.sin(angle)] as const;
  };
  const sector = (from: number, share: number) => {
    const [startX, startY] = at(from, PIE.radius);
    const [endX, endY] = at(from + share, PIE.radius);
    return `M${centre} ${centre}L${startX} ${startY}A${PIE.radius} ${PIE.radius} 0 ${share > 0.5 ? 1 : 0} 1 ${endX} ${endY}Z`;
  };

  return (
    <div className="result-chart__pie">
      <svg viewBox={`0 0 ${PIE.size} ${PIE.size}`} role="img" aria-label={name}>
        {drawn.map((slice, index) => {
          const [labelX, labelY] = at(slice.from + slice.share / 2, PIE.radius * 0.65);
          return (
            <g key={index}>
              {drawn.length === 1 ? (
                <circle className={seriesClass(index)} cx={centre} cy={centre} r={PIE.radius} />
              ) : (
                <path
                  className={`${seriesClass(index)} result-chart__slice`}
                  d={sector(slice.from, slice.share)}
                />
              )}
              {slice.share >= 0.04 && (
                <text className="result-chart__number" x={labelX} y={labelY + 5} textAnchor="middle">
                  {index + 1}
                </text>
              )}
            </g>
          );
        })}
      </svg>
      <ol className="result-chart__legend result-chart__legend--pie" aria-label={t('workflow.chart.legend')}>
        {drawn.map((slice, index) => (
          <li key={index}>
            <Swatch className={seriesClass(index)} line={false} />
            <span aria-hidden="true">{index + 1}.</span>
            {t('workflow.chart.share', {
              label: slice.label ?? t('workflow.chart.others'),
              value: formatNumber(slice.value, locale),
              percent: formatNumber(slice.share, locale, {
                style: 'percent',
                maximumFractionDigits: 1,
              }),
              interpolation: { escapeValue: false },
            })}
          </li>
        ))}
      </ol>
    </div>
  );
}
