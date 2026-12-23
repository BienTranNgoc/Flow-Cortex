import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  SCHEMES,
  contrastRatio,
  createTokenResolver,
  loadTokenBlocks,
  relativeLuminance,
} from './contrastTestUtils';

const tokensPath = './tokens.css';
const { token } = createTokenResolver(
  loadTokenBlocks(readFileSync(new URL(tokensPath, import.meta.url), 'utf8')),
);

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
  ['red', 'btn-bg'],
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
  ...['paper', 'paper-2', 'paper-3', 'card-surface', 'btn-bg', 'btn-bg-hover', 'red-soft'].map(
    (s): [string, string] => ['ink-2', s],
  ),
  ...['btn-bg-hover', 'line-3', 'red-soft'].map((s): [string, string] => ['ink', s]),
  ['ink-3', 'card-surface'],
  ['ink-5', 'input-bg'],
  ['paper-2', 'ink'],
  ['red-foreground', 'red'],
  ['red-foreground', 'red-hover'],
];

const borderPairs: [string, string][] = [
  ...['input-bg', 'paper', 'paper-2', 'paper-3', 'card-surface', 'red-soft'].map(
    (s): [string, string] => ['input-border', s],
  ),
  ...['paper', 'paper-3', 'card-surface', 'primary-soft', 'red-soft'].map(
    (s): [string, string] => ['primary', s],
  ),
  ['input-border-hover', 'input-bg'],
  ['red', 'input-bg'],
  ['edge', 'paper-2'],
  ['edge', 'paper-3'],
  ['green', 'paper-2'],
  ['primary', 'paper-2'],
  ['red-strong', 'input-bg'],
];

for (let series = 1; series <= 6; series++) {
  borderPairs.push([`chart-${series}`, 'card-surface']);
  textPairs.push(['chart-on', `chart-${series}`]);
}

describe.each(SCHEMES)('shared token contrast, %s scheme', (scheme) => {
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
