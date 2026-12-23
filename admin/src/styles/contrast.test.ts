import { readFileSync } from 'node:fs';
import {
  SCHEMES,
  type Scheme,
  contrastRatio,
  createTokenResolver,
  loadTokenBlocks,
  mixHex,
} from '@flow-cortex/ui-kit/styles/contrast-test-utils';

// Vite rewrites a literal `new URL('./x.css', import.meta.url)`; variable paths stay file URLs.
const sharedTokensPath = '../../../packages/ui-kit/src/styles/tokens.css';
const localTokensPath = './tokens.css';
const { token } = createTokenResolver(
  loadTokenBlocks(
    readFileSync(new URL(sharedTokensPath, import.meta.url), 'utf8'),
    readFileSync(new URL(localTokensPath, import.meta.url), 'utf8'),
  ),
  'admin-',
);

const translucent =
  /^color-mix\(in srgb,\s*var\(--(?:admin-)?([\w-]+)\)\s+(\d+)%,\s*transparent\)$/;

function flatten(scheme: Scheme, name: string, base: string): string {
  const value = token(name, scheme);
  const [, overlay, pct] = translucent.exec(value) ?? [];
  return overlay && pct ? mixHex(token(overlay, scheme), base, Number(pct)) : value;
}

const surfaces = ['paper', 'paper-2', 'paper-3', 'card-surface', 'chrome-hover', 'chrome-active'];

const textPairs: [string, string][] = [
  ...['ink', 'ink-3'].flatMap((text) => surfaces.map((s): [string, string] => [text, s])),
  ...['paper', 'paper-2', 'paper-3'].map((s): [string, string] => ['ink-5', s]),
  ['primary', 'chrome-active'],
  ['primary-foreground', 'primary'],
  ['primary-foreground', 'primary-hover'],
  ['green', 'green-soft'],
  ['blue', 'blue-soft'],
];

const pillOverSurface: [string, string, string][] = [
  ['pill-info-fg', 'pill-info-bg', 'card-surface-2'],
  ['ink-3', 'pill-muted-bg', 'card-surface-2'],
];

const borderPairs: [string, string][] = [
  ['input-border', 'paper'],
  ['input-border', 'paper-2'],
];

describe.each(SCHEMES)('admin token contrast, %s scheme', (scheme) => {
  it.each(textPairs)('text --admin-%s on --admin-%s is at least 4.5:1', (text, background) => {
    expect(contrastRatio(token(text, scheme), token(background, scheme))).toBeGreaterThanOrEqual(
      4.5,
    );
  });

  it.each(pillOverSurface)(
    'pill text --admin-%s on --admin-%s over --admin-%s is at least 4.5:1',
    (text, background, surface) => {
      const flat = flatten(scheme, background, token(surface, scheme));
      expect(contrastRatio(token(text, scheme), flat)).toBeGreaterThanOrEqual(4.5);
    },
  );

  it.each(borderPairs)('border --admin-%s on --admin-%s is at least 3:1', (border, background) => {
    expect(contrastRatio(token(border, scheme), token(background, scheme))).toBeGreaterThanOrEqual(
      3,
    );
  });
});
