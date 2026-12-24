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
const blocks = loadTokenBlocks(
  readFileSync(new URL(sharedTokensPath, import.meta.url), 'utf8'),
  readFileSync(new URL(localTokensPath, import.meta.url), 'utf8'),
);
const { raw, token } = createTokenResolver(blocks);

function stops(name: string, scheme: Scheme): string[] {
  return raw(name, scheme).match(/#[0-9a-fA-F]{6}\b/g) ?? [];
}

// Member-specific and auth pairs (base shared pairs are locked in @flow-cortex/ui-kit).
const memberTextPairs: [string, string][] = [
  ['accent', 'paper'],
  ['accent', 'paper-3'],
  ['paper', 'ink'],
  ['ink-3', 'line'],
  ['ink', 'green-soft'],
  ['ink-2', 'paper'],
  ['ink-2', 'paper-3'],
  ['ink-2', 'input-bg'],
  ['ink-4', 'paper'],
  ['ink-4', 'paper-3'],
  ['ink-5', 'paper'],
  ['ink-5', 'paper-2'],
  ['ink-5', 'paper-3'],
  ['status-success-fg', 'status-success-bg'],
  ['status-warning-fg', 'status-warning-bg'],
  ['status-danger-fg', 'status-danger-bg'],
  ['status-info-fg', 'status-info-bg'],
  ['accent', 'paper-3'],
  ['teal-bright', 'paper-2'],
  ['teal-bright', 'paper-3'],
  ['primary-foreground', 'green-bright'],
  ['green-bright', 'paper-3'],
  ['green-vivid', 'paper'],
  ['green-vivid', 'paper-3'],
  ['red-light', 'paper-3'],
  ['auth-progress-on', 'auth-progress-from'],
  ['auth-progress-on', 'auth-progress-to'],
  ['auth-ink', 'auth-card'],
  ['auth-ink-3', 'auth-card'],
  ['auth-accent', 'auth-card'],
  ['auth-on-ocean', 'auth-google'],
  ['auth-ink-4', 'auth-field'],
  ['auth-on-ocean', 'auth-noel-night'],
  ['auth-on-ocean', 'auth-noel-dusk'],
  ['auth-on-ocean', 'auth-tet-red'],
  ['auth-on-ocean', 'auth-tet-deep'],
  ['auth-tet-gold-light', 'auth-tet-red'],
  ['auth-tet-gold-light', 'auth-tet-deep'],
];

const compositeTextPairs: [string, string, number, string][] = [
  ['auth-ink', 'auth-on-ocean', 34, 'auth-ocean'],
  ['auth-on-ocean', 'auth-glass-dark', 45, 'auth-ocean'],
  ['auth-accent', 'auth-card', 90, 'auth-ink'],
  ['auth-ink-3', 'auth-card', 90, 'auth-ink'],
  // The greeting can reach the soft circle behind the banner mascot.
  ['auth-on-ocean', 'auth-on-ocean', 7, 'auth-noel-dusk'],
  ['auth-on-ocean', 'auth-on-ocean', 7, 'auth-tet-red'],
];

const compositeBorderPairs: [string, number, string][] = [
  ['red-strong', 55, 'auth-field'],
  ['red-strong', 55, 'auth-card'],
];

const authBorderPairs: [string, string][] = ['input-bg', 'paper', 'paper-2', 'paper-3'].map((s) => [
  'input-border',
  s,
]);
authBorderPairs.push(
  ['edge', 'paper-2'],
  ['edge', 'paper-3'],
  ['green', 'paper-2'],
  ['primary', 'paper-2'],
  ['red-strong', 'input-bg'],
  ['auth-field-border', 'auth-field'],
  ['auth-field-border', 'auth-card'],
);

describe.each(SCHEMES)('member token contrast, %s scheme', (scheme) => {
  it.each(memberTextPairs)('text --%s on --%s is at least 4.5:1', (text, background) => {
    expect(contrastRatio(token(text, scheme), token(background, scheme))).toBeGreaterThanOrEqual(
      4.5,
    );
  });

  it('text --auth-on-ocean on every --auth-gradient-cta stop is at least 4.5:1', () => {
    const gradientStops = stops('auth-gradient-cta', scheme);
    expect(gradientStops.length).toBeGreaterThanOrEqual(2);
    for (const stop of gradientStops) {
      expect(contrastRatio(token('auth-on-ocean', scheme), stop)).toBeGreaterThanOrEqual(4.5);
    }
  });

  it.each(compositeTextPairs)(
    'text --%s on --%s at %d%% over --%s is at least 4.5:1',
    (text, overlay, pct, base) => {
      const background = mixHex(token(overlay, scheme), token(base, scheme), pct);
      expect(contrastRatio(token(text, scheme), background)).toBeGreaterThanOrEqual(4.5);
    },
  );

  it.each(authBorderPairs)('border --%s on --%s is at least 3:1', (border, background) => {
    expect(contrastRatio(token(border, scheme), token(background, scheme))).toBeGreaterThanOrEqual(
      3,
    );
  });

  it.each(compositeBorderPairs)(
    'border --%s at %d%% over --auth-ink on --%s is at least 3:1',
    (border, pct, background) => {
      const edge = mixHex(token(border, scheme), token('auth-ink', scheme), pct);
      expect(contrastRatio(edge, token(background, scheme))).toBeGreaterThanOrEqual(3);
    },
  );
});

describe('auth token invariance', () => {
  it('never overrides --auth-* tokens in dark mode', () => {
    expect(blocks.dark).not.toMatch(/--auth-/);
    for (const name of [
      'auth-gradient-cta',
      'auth-glow',
      'auth-progress-from',
      'auth-progress-to',
      'auth-progress-on',
      'auth-card',
    ]) {
      expect(raw(name, 'dark')).toBe(raw(name, 'light'));
    }
  });
});
