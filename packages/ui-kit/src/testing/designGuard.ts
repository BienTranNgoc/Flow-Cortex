import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import postcss from 'postcss';

export type Source = { file: string; text: string };

export type GuardKind =
  | 'breakpoint'
  | 'font-size'
  | 'page-width'
  | 'radius'
  | 'raw-button'
  | 'raw-dialog'
  | 'raw-heading'
  | 'raw-table'
  | 'spacing'
  | 'z-index';

/** Occurrences per file; a file with none is left out. */
export type FileCounts = Record<string, number>;
export type GuardCounts = Record<GuardKind, FileCounts>;
export type GuardRecord = Partial<GuardCounts>;

/** Kinds that already have a shared replacement in both apps. Add a kind here once it has one. */
export const ENFORCED_KINDS: readonly GuardKind[] = [
  'breakpoint',
  'font-size',
  'radius',
  'spacing',
];

const INSTEAD: Record<GuardKind, string> = {
  breakpoint: 'use 480, 768, 1024 or 1440px (a maximum may be 1px or .02px below)',
  'font-size': 'use a type size token, var(--fs-*)',
  'page-width': 'use the shared PageLayout widths',
  radius: 'use a radius token, var(--radius-*)',
  'raw-button': 'use the shared Button, ButtonLink or IconButton',
  'raw-dialog': 'use the shared Dialog or ConfirmDialog',
  'raw-heading': 'use the shared PageHeader',
  'raw-table': 'use the shared DataTable',
  spacing: 'use a spacing token, var(--sp-*)',
  'z-index': 'use a layer token',
};

const BREAKPOINTS = [480, 768, 1024, 1440];
const PAGE_WIDTH_FROM = 700;

const RAW_ELEMENTS: [GuardKind, RegExp][] = [
  ['raw-button', /<button(?![\w.-])/g],
  ['raw-dialog', /<dialog(?![\w.-])/g],
  ['raw-heading', /<h1(?![\w.-])/g],
  ['raw-table', /<table(?![\w.-])/g],
];

const TOKEN_PROPERTIES: [GuardKind, RegExp][] = [
  ['font-size', /^font-size$/],
  ['radius', /^border-(?:[a-z]+-[a-z]+-)?radius$/],
  ['spacing', /^(?:(?:margin|padding)(?:-[a-z-]+)?|gap|row-gap|column-gap)$/],
  ['z-index', /^z-index$/],
];

const NEUTRAL_KEYWORDS = new Set([
  'auto',
  'inherit',
  'initial',
  'unset',
  'revert',
  'normal',
  'none',
]);
const ZERO = /^[+-]?(?:0+(?:\.0*)?|\.0+)(?:[a-z]+)?$/;
const PERCENTAGE = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)%$/;
const PLAIN_NUMBER = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$/;
const LENGTH = /^([+-]?(?:\d+(?:\.\d*)?|\.\d+))(px|rem|em)$/;
const FUNCTION = /^([a-z-]*)\(([\s\S]*)\)$/;
const MATH_FUNCTIONS = new Set(['', 'calc', 'min', 'max', 'clamp']);

const byName = (a: string, b: string) => a.localeCompare(b, 'en');

/** Splits on spaces, commas, `/` and `*` outside parentheses. */
function parts(value: string): string[] {
  const found: string[] = [];
  let depth = 0;
  let current = '';
  for (const char of value) {
    if (char === '(') depth += 1;
    if (char === ')') depth -= 1;
    if (depth === 0 && /[\s,/*]/.test(char)) {
      found.push(current);
      current = '';
    } else {
      current += char;
    }
  }
  found.push(current);
  return found.filter((part) => part !== '' && part !== '+' && part !== '-');
}

function isNeutral(part: string): boolean {
  if (NEUTRAL_KEYWORDS.has(part) || ZERO.test(part) || PERCENTAGE.test(part)) return true;
  const [, name, inner] = FUNCTION.exec(part) ?? [];
  if (name === undefined || inner === undefined) return false;
  // The device inset has no token; a plain number inside calc() only scales or negates one.
  if (name === 'var' || name === 'env') return true;
  return (
    MATH_FUNCTIONS.has(name) &&
    parts(inner).every((item) => PLAIN_NUMBER.test(item) || isNeutral(item))
  );
}

function toPx(length: string): number | undefined {
  if (ZERO.test(length)) return 0;
  const [, amount, unit] = LENGTH.exec(length) ?? [];
  if (amount === undefined) return undefined;
  return Number(amount) * (unit === 'px' ? 1 : 16);
}

/** Lengths written out in a value, also inside functions, but not inside `var()`. */
function writtenLengths(value: string): number[] {
  return parts(value).flatMap((part) => {
    const [, name, inner] = FUNCTION.exec(part) ?? [];
    if (inner !== undefined) return name === 'var' ? [] : writtenLengths(inner);
    const px = toPx(part);
    return px === undefined ? [] : [px];
  });
}

function isBreakpoint(length: string, isMaximum: boolean): boolean {
  const px = toPx(length.trim());
  if (px === undefined) return false;
  if (px === 0) return true;
  const offsets = isMaximum ? [0, 1, 0.02] : [0];
  return BREAKPOINTS.some((allowed) =>
    offsets.some((offset) => Math.abs(allowed - offset - px) < 0.001),
  );
}

function mediaWidthsOutside(params: string): number {
  const query = params.toLowerCase();
  let outside = 0;
  const check = (length: string, isMaximum: boolean) => {
    if (!isBreakpoint(length, isMaximum)) outside += 1;
  };
  for (const [, bound, length] of query.matchAll(/\(\s*(?:(min|max)-)?width\s*:([^()]+)\)/g)) {
    if (length !== undefined) check(length, bound === 'max');
  }
  for (const [, before, left, right, after] of query.matchAll(
    /\((?:([^()<>=]+)([<>]=?))?\s*width\s*(?:([<>]=?)([^()<>=]+))?\)/g,
  )) {
    if (before !== undefined) check(before, left === '>=');
    if (after !== undefined) check(after, right === '<=');
  }
  return outside;
}

/** Drops comments; `/*` inside a word or string such as "image/*" does not open one. */
function withoutComments(source: string): string {
  return source
    .replace(/(^|[\s{}(),;>])\/\*[\s\S]*?\*\//g, '$1')
    .replace(/(^|\s)\/\/.*$/gm, '$1');
}

function isCounted(file: string): boolean {
  return !/\.(?:test|spec)\.[a-z]+$/.test(file) && file !== 'src/styles/tokens.css';
}

export function countKinds(sources: readonly Source[]): GuardCounts {
  const counts: GuardCounts = {
    breakpoint: {},
    'font-size': {},
    'page-width': {},
    radius: {},
    'raw-button': {},
    'raw-dialog': {},
    'raw-heading': {},
    'raw-table': {},
    spacing: {},
    'z-index': {},
  };
  const add = (kind: GuardKind, file: string, amount: number) => {
    if (amount > 0) counts[kind][file] = (counts[kind][file] ?? 0) + amount;
  };

  for (const { file, text } of sources) {
    if (!isCounted(file)) continue;
    if (file.endsWith('.tsx')) {
      const code = withoutComments(text);
      for (const [kind, tag] of RAW_ELEMENTS) add(kind, file, [...code.matchAll(tag)].length);
    }
    if (file.endsWith('.css')) {
      const root = postcss.parse(text);
      root.walkAtRules(/^media$/i, (rule) => {
        add('breakpoint', file, mediaWidthsOutside(rule.params));
      });
      root.walkDecls((decl) => {
        const prop = decl.prop.toLowerCase();
        const value = decl.value.toLowerCase();
        for (const [kind, property] of TOKEN_PROPERTIES) {
          if (property.test(prop) && !parts(value).every(isNeutral)) add(kind, file, 1);
        }
        if (prop === 'font' && writtenLengths(value).some((px) => px > 0)) {
          add('font-size', file, 1);
        }
        if (prop === 'max-width' && writtenLengths(value).some((px) => px >= PAGE_WIDTH_FROM)) {
          add('page-width', file, 1);
        }
      });
    }
  }
  return counts;
}

/** One readable line per file whose count differs from the record. */
export function compareWithRecord(
  counts: GuardCounts,
  record: GuardRecord,
  updateCommand: string,
  kinds: readonly GuardKind[] = ENFORCED_KINDS,
): string[] {
  return kinds.flatMap((kind) => {
    const recorded = record[kind] ?? {};
    const names = new Set([...Object.keys(recorded), ...Object.keys(counts[kind])]);
    const files = [...names].sort(byName);
    return files.flatMap((file) => {
      const before = recorded[file] ?? 0;
      const now = counts[kind][file] ?? 0;
      if (now === before) return [];
      const line = `${file}: ${kind}, recorded ${before}, found ${now}`;
      return now > before
        ? [`${line}; ${INSTEAD[kind]}`]
        : [`${line}; lower the record from the repository root: ${updateCommand}`];
    });
  });
}

/**
 * The record to store for these counts. Throws when a count would rise; a kind that has no record
 * yet is written as it is found.
 */
export function updatedRecord(
  counts: GuardCounts,
  record: GuardRecord,
  kinds: readonly GuardKind[] = ENFORCED_KINDS,
): GuardRecord {
  const raised: string[] = [];
  const next: GuardRecord = {};
  for (const kind of [...kinds].sort(byName)) {
    const recorded = record[kind];
    const files: FileCounts = {};
    for (const file of Object.keys(counts[kind]).sort(byName)) {
      const now = counts[kind][file] ?? 0;
      const before = recorded?.[file] ?? 0;
      if (recorded && now > before) {
        raised.push(`${file}: ${kind}, recorded ${before}, found ${now}; ${INSTEAD[kind]}`);
      }
      files[file] = now;
    }
    next[kind] = files;
  }
  if (raised.length > 0) {
    throw new Error(
      `The design guard record can only go down; nothing was written. For a renamed file, rename its line in the record by hand.\n${raised.join('\n')}`,
    );
  }
  return next;
}

export function formatRecord(record: GuardRecord): string {
  return `${JSON.stringify(record, null, 2)}\n`;
}

/** Index of the parenthesis that closes the one opened just before `start`. */
function closingParenthesis(value: string, start: number): number {
  let depth = 1;
  for (let index = start; index < value.length; index += 1) {
    if (value[index] === '(') depth += 1;
    if (value[index] === ')') depth -= 1;
    if (depth === 0) return index;
  }
  return value.length;
}

/** Names read by `var()` with nothing to fall back on. A fallback is only read for a missing name. */
function missingTokens(value: string, declared: ReadonlySet<string>): string[] {
  const opener = /(?<![\w-])var\(/i.exec(value);
  if (opener === null) return [];
  const start = opener.index + opener[0].length;
  const end = closingParenthesis(value, start);
  const [name = '', ...fallback] = value.slice(start, end).split(',');
  const rest = missingTokens(value.slice(end), declared);
  if (declared.has(name.trim())) return rest;
  if (fallback.length === 0) return [name.trim(), ...rest];
  return [...missingTokens(fallback.join(','), declared), ...rest];
}

/** A token set from a component: an object key, or a `setProperty` call. */
const WRITTEN_TOKENS = [
  /['"`](--[\w-]+)['"`](?:\s+as\s+\w+)?\s*(?:\]\s*)?:/g,
  /setProperty\(\s*['"`](--[\w-]+)['"`]/g,
];

/** `file:line --token` for every token a stylesheet reads but no stylesheet or component declares. */
export function undeclaredTokens(sources: readonly Source[]): string[] {
  const declared = new Set<string>();
  const stylesheets = sources
    .filter(({ file }) => file.endsWith('.css'))
    .map(({ file, text }) => ({ file, root: postcss.parse(text) }));
  for (const { root } of stylesheets) {
    root.walkDecls(/^--/, (decl) => {
      declared.add(decl.prop);
    });
    root.walkAtRules('property', (rule) => {
      declared.add(rule.params.trim());
    });
  }
  for (const { file, text } of sources) {
    if (file.endsWith('.css')) continue;
    const code = withoutComments(text);
    for (const [, name] of WRITTEN_TOKENS.flatMap((written) => [...code.matchAll(written)])) {
      if (name !== undefined) declared.add(name);
    }
  }

  const found: string[] = [];
  for (const { file, root } of stylesheets) {
    root.walkDecls((decl) => {
      for (const name of missingTokens(decl.value, declared)) {
        found.push(`${file}:${decl.source?.start?.line ?? 0} ${name}`);
      }
    });
  }
  return found;
}

/** Stylesheets and scripts under the app's `src`, without tests, sorted by path. */
export function readAppSources(appRoot: string): Source[] {
  return readdirSync(join(appRoot, 'src'), { recursive: true, encoding: 'utf8' })
    .map((file) => `src/${file.replaceAll('\\', '/')}`)
    .filter((file) => /\.(?:css|tsx?)$/.test(file) && !/\.(?:test|spec)\.[a-z]+$/.test(file))
    .sort(byName)
    .map((file) => ({ file, text: readFileSync(join(appRoot, file), 'utf8') }));
}

/** Compares an app with its record file, or rewrites that file when `update` is set. */
export function checkRecordFile(options: {
  sources: readonly Source[];
  recordPath: string;
  updateCommand: string;
  update: boolean;
}): string[] {
  const { sources, recordPath, updateCommand, update } = options;
  const counts = countKinds(sources);
  const record: GuardRecord = existsSync(recordPath)
    ? (JSON.parse(readFileSync(recordPath, 'utf8')) as GuardRecord)
    : {};
  if (update) {
    const next = updatedRecord(counts, record);
    writeFileSync(recordPath, formatRecord(next));
    return compareWithRecord(counts, next, updateCommand);
  }
  return compareWithRecord(counts, record, updateCommand);
}
