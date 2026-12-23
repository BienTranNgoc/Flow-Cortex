import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';

const tokensPath = './tokens.css';
const css = readFileSync(new URL(tokensPath, import.meta.url), 'utf8');

function block(openerPattern: RegExp, label: string): string {
  const opener = openerPattern.exec(css);
  if (!opener) throw new Error(`${label} block not found in tokens.css`);
  return css.slice(opener.index + opener[0].length, css.indexOf('\n}', opener.index));
}

const root = block(/(?:^|\n):root\s*\{/, ':root');
const darkRoot = block(/(?:^|\n):root\[data-theme='dark'\]\s*\{/, 'dark');

const schemes = ['light', 'dark'] as const;
type Scheme = (typeof schemes)[number];

function raw(name: string, scheme: Scheme): string {
  const pattern = new RegExp(`(?:^|\\s)--${name}:\\s*([^;]+);`);
  const value =
    (scheme === 'dark' ? pattern.exec(darkRoot)?.[1] : undefined) ?? pattern.exec(root)?.[1];
  if (!value) throw new Error(`token --${name} not declared`);
  return value.trim();
}

function token(name: string, scheme: Scheme): string {
  const value = raw(name, scheme);
  const alias = /^var\(--([\w-]+)\)$/.exec(value)?.[1];
  return alias ? token(alias, scheme) : value;
}

function relativeLuminance(hex: string): number {
  if (!/^#[0-9a-fA-F]{6}$/.test(hex)) throw new Error(`not a six-digit hex colour: ${hex}`);
  const linear = (start: number) => {
    const c = parseInt(hex.slice(start, start + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * linear(1) + 0.7152 * linear(3) + 0.0722 * linear(5);
}

function contrastRatio(a: string, b: string): number {
  const la = relativeLuminance(a);
  const lb = relativeLuminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

const surfaces = [
  'paper',
  'paper-2',
  'paper-3',
  'card-surface',
  'card-surface-2',
  'input-bg',
  'btn-bg',
  'chrome-hover',
  'chrome-active',
];

const textPairs: [string, string][] = [
  ...surfaces.map((s): [string, string] => ['ink', s]),
  ...['paper', 'paper-2', 'paper-3', 'input-bg', 'chrome-hover', 'chrome-active'].map(
    (s): [string, string] => ['ink-3', s],
  ),
  ...['paper', 'paper-2', 'paper-3'].map((s): [string, string] => ['ink-5', s]),
  ...['paper', 'paper-2', 'paper-3', 'primary-soft'].map((s): [string, string] => [
    'primary-ink',
    s,
  ]),
  ...['paper', 'paper-3', 'chrome-active', 'primary-soft'].map((s): [string, string] => [
    'primary',
    s,
  ]),
  ['primary-foreground', 'primary'],
  ['primary-foreground', 'primary-hover'],
  ['input-placeholder', 'input-bg'],
  ['input-text', 'input-bg'],
  ['red', 'paper'],
  ['red', 'paper-2'],
  ['red', 'paper-3'],
  ['red', 'red-soft'],
  ['warning', 'warning-soft'],
  ['green', 'green-soft'],
  ['blue', 'blue-soft'],
  ['tone-blue-text', 'tone-blue-bg'],
  ['tone-cyan-text', 'tone-cyan-bg'],
  ['tone-violet-text', 'tone-violet-bg'],
  ['tone-amber-text', 'tone-amber-bg'],
  ['green-bright', 'tone-green-bg'],
  ['tone-rose-text', 'tone-rose-bg'],
];

const borderPairs: [string, string][] = [
  ...['input-bg', 'paper', 'paper-2', 'paper-3'].map((s): [string, string] => ['input-border', s]),
  ['edge', 'paper-2'],
  ['edge', 'paper-3'],
  ['green', 'paper-2'],
  ['primary', 'paper-2'],
  ['red-strong', 'input-bg'],
];

describe.each(schemes)('shared token contrast, %s scheme', (scheme) => {
  it.each(textPairs)('text --%s on --%s is at least 4.5:1', (text, background) => {
    expect(contrastRatio(token(text, scheme), token(background, scheme))).toBeGreaterThanOrEqual(
      4.5,
    );
  });

  it.each(borderPairs)('border --%s on --%s is at least 3:1', (border, background) => {
    expect(contrastRatio(token(border, scheme), token(background, scheme))).toBeGreaterThanOrEqual(
      3,
    );
  });

  it('maintains visual luminance ordering from --ink through --ink-5', () => {
    const luminances = ['ink', 'ink-2', 'ink-3', 'ink-4', 'ink-5'].map((name) =>
      relativeLuminance(token(name, scheme)),
    );
    for (let i = 1; i < luminances.length; i += 1) {
      if (scheme === 'light') {
        expect(luminances[i]!).toBeGreaterThan(luminances[i - 1]!);
      } else {
        expect(luminances[i]!).toBeLessThan(luminances[i - 1]!);
      }
    }
  });
});
