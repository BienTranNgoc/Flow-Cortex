import type { TFunction } from 'i18next';
import { formatNumber } from '../../lib/format';
import type { Locale } from '../../lib/i18n';

type Report = Record<string, unknown>;

interface FieldDefinition {
  labelKey: string;
  keys: readonly string[];
  format: (report: Report, t: TFunction, locale: Locale) => string | null;
}

export interface OutputField {
  label: string;
  value: string;
}

const scalar = (value: unknown) =>
  typeof value === 'string' || typeof value === 'number' || typeof value === 'boolean'
    ? String(value)
    : null;

const text = (key: string) => (report: Report) => scalar(report[key]);

/** One decimal, rounded by `toFixed` and grouped in vi only, so English keeps its old output. */
const oneDecimal = (value: number, locale: Locale) =>
  formatNumber(Number(value.toFixed(1)), locale, {
    useGrouping: locale === 'vi',
    minimumFractionDigits: 1,
    maximumFractionDigits: 1,
  });

const seconds = (ms: unknown, t: TFunction, locale: Locale) =>
  typeof ms === 'number'
    ? t('common.units.seconds', { value: oneDecimal(ms / 1000, locale) })
    : null;

const megabytes = (bytes: unknown, t: TFunction, locale: Locale) =>
  typeof bytes === 'number'
    ? t('common.units.megabytes', { value: oneDecimal(bytes / (1024 * 1024), locale) })
    : null;

/** The one label table for structured step output: what the page shows and the summary file lists. */
const FIELDS: readonly FieldDefinition[] = [
  {
    labelKey: 'workflow.output.field.duration',
    keys: ['durationMs', 'durationSeconds'],
    format: (report, t, locale) => {
      if (report.durationMs !== undefined) return seconds(report.durationMs, t, locale);
      return typeof report.durationSeconds === 'number'
        ? seconds(report.durationSeconds * 1000, t, locale)
        : null;
    },
  },
  {
    labelKey: 'workflow.output.field.dimensions',
    keys: ['width', 'height'],
    format: ({ width, height }) =>
      typeof width === 'number' && typeof height === 'number' ? `${width} × ${height}` : null,
  },
  {
    labelKey: 'workflow.output.field.aspectRatio',
    keys: ['aspectRatio'],
    format: text('aspectRatio'),
  },
  {
    labelKey: 'workflow.output.field.resolution',
    keys: ['resolution'],
    format: text('resolution'),
  },
  {
    labelKey: 'workflow.output.field.voice',
    keys: ['voice'],
    format: text('voice'),
  },
  {
    labelKey: 'workflow.output.field.speechSpeed',
    keys: ['speed'],
    format: text('speed'),
  },
  {
    labelKey: 'workflow.output.field.format',
    keys: ['format'],
    format: text('format'),
  },
  {
    labelKey: 'workflow.output.field.videoCodec',
    keys: ['videoCodec'],
    format: text('videoCodec'),
  },
  {
    labelKey: 'workflow.output.field.audioCodec',
    keys: ['audioCodec'],
    format: text('audioCodec'),
  },
  {
    labelKey: 'workflow.output.field.voicedLines',
    keys: ['voicedLines'],
    format: text('voicedLines'),
  },
  {
    labelKey: 'workflow.output.field.spedUpLines',
    keys: ['spedUpLines'],
    format: text('spedUpLines'),
  },
  {
    labelKey: 'workflow.output.field.cutLines',
    keys: ['cutLines'],
    format: text('cutLines'),
  },
];

/** Keys omitted from summary view; non-ad-video runs retain them under "Show raw". */
const TECHNICAL_KEYS: ReadonlySet<string> = new Set([
  'container',
  'profile',
  'provider',
  'renderer',
  'sourceRevisionId',
]);

const KNOWN_KEYS: ReadonlySet<string> = new Set(FIELDS.flatMap((field) => field.keys));

function humanise(key: string): string {
  const words = key
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[_-]+/g, ' ')
    .trim()
    .toLowerCase();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** A key outside the table gets a humanised label; a nested value is left to "Show raw". */
function otherField(key: string, value: unknown, t: TFunction, locale: Locale): OutputField | null {
  if (key.endsWith('Bytes')) {
    const size = megabytes(value, t, locale);
    return size === null ? null : { label: humanise(key.slice(0, -'Bytes'.length)), value: size };
  }
  const shown = scalar(value);
  return shown === null ? null : { label: humanise(key), value: shown };
}

/** The output parsed as a JSON object, or `null` when it is anything else (plain text, a list…). */
export function parseReport(output: string): Report | null {
  try {
    const parsed: unknown = JSON.parse(output);
    return typeof parsed === 'object' && parsed !== null && !Array.isArray(parsed)
      ? (parsed as Report)
      : null;
  } catch {
    return null;
  }
}

/** The labelled fields of a report, in table order: absent (`null`) and technical fields left out. */
export function outputFields(report: Report, t: TFunction, locale: Locale): OutputField[] {
  const known = FIELDS.flatMap((field) => {
    const value = field.format(report, t, locale);
    return value === null ? [] : [{ label: t(field.labelKey), value }];
  });
  const others = Object.entries(report).flatMap(([key, value]) => {
    if (KNOWN_KEYS.has(key) || TECHNICAL_KEYS.has(key)) {
      return [];
    }
    const field = otherField(key, value, t, locale);
    return field ? [field] : [];
  });
  return [...known, ...others];
}
