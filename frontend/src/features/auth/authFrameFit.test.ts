import { readFileSync } from 'node:fs';

// Vite rewrites a literal `new URL('./x.css', import.meta.url)`; a variable path stays a file URL.
const stylesheetPath = './AuthShell.css';
const css = readFileSync(new URL(stylesheetPath, import.meta.url), 'utf8').replace(
  /\/\*[\s\S]*?\*\//g,
  '',
);

function blockAfter(source: string, opener: string): string {
  const start = source.indexOf(`${opener} {`);
  if (start === -1) return '';
  const open = source.indexOf('{', start);
  let depth = 0;
  for (let at = open; at < source.length; at += 1) {
    if (source[at] === '{') depth += 1;
    if (source[at] === '}') depth -= 1;
    if (depth === 0) return source.slice(open + 1, at);
  }
  return '';
}

function topRule(selector: string): string {
  return blockAfter(css, `\n${selector}`);
}

function lengths(block: string): Record<string, number[]> {
  return Object.fromEntries(
    Array.from(block.matchAll(/(--auth-[\w-]+):\s*([^;]+);/g), ([, name, value]) => [
      name!,
      Array.from(value!.matchAll(/(\d+(?:\.\d+)?)px/g), (px) => Number(px[1])),
    ]),
  );
}

const pixels = (block: string, property: string) =>
  Number(new RegExp(`(?:^|\\s)${property}:\\s*(\\d+)px;`).exec(block)?.[1]);

const COMPACT = '@media (min-width: 640px) and (max-height: 860px)';
const TIGHT = '@media (min-width: 640px) and (max-height: 700px)';
const PHONE = '@media (max-width: 639px) and (max-height: 780px)';
const TALL_FORM = '.auth-shell:has(.auth-field-row, .auth-divider)';

const SPACING = [
  '--auth-card-pad',
  '--auth-peek',
  '--auth-title-gap',
  '--auth-lead-gap',
  '--auth-subtitle-gap',
  '--auth-field-gap',
  '--auth-divider-gap',
  '--auth-footnote-gap',
];

describe('auth frame fit', () => {
  it('centres the card between equal gaps and never offsets it', () => {
    const zone = topRule('.auth-shell__zone');
    expect(zone).toMatch(/align-items:\s*center;/);
    expect(zone).toMatch(/min-height:\s*100svh;/);
    expect(zone).toMatch(/padding-block:\s*var\(--auth-gap\);/);
    expect(topRule('.auth-card')).not.toMatch(/(?:^|\s)(?:margin[\w-]*|top|translate):/);
  });

  it.each([
    ['compact', COMPACT],
    ['tight', TIGHT],
    ['short phone', PHONE],
  ])('reduces every spacing in the %s step', (_name, query) => {
    const base = lengths(topRule('.auth-shell'));
    const step = lengths(blockAfter(css, query));
    for (const name of SPACING) {
      expect(base[name]?.length, name).toBeGreaterThan(0);
      expect(step[name], name).toHaveLength(base[name]!.length);
      step[name]!.forEach((value, index) => {
        expect(value, name).toBeLessThan(base[name]![index]!);
      });
    }
  });

  it('tightens the taller forms before the height steps start', () => {
    const base = lengths(topRule('.auth-shell'));
    const tall = lengths(blockAfter(css, TALL_FORM));
    for (const name of ['--auth-gap', '--auth-card-pad', '--auth-field-gap']) {
      expect(tall[name]?.[0], name).toBeLessThan(base[name]![0]!);
    }
    expect(tall['--auth-peek-rise']![0]).toBeLessThanOrEqual(tall['--auth-gap']![0]!);
  });

  it('puts the tight step after the compact one so it wins in a short window', () => {
    expect(css.indexOf(COMPACT)).toBeGreaterThan(-1);
    expect(css.indexOf(TIGHT)).toBeGreaterThan(css.indexOf(COMPACT));
  });

  it('gives a short, narrow window the bottom gap back below the language toggle', () => {
    const narrow = '@media (min-width: 640px) and (max-width: 799px)';
    const short = `${narrow} and (max-height: 860px)`;
    const top = lengths(blockAfter(css, narrow))['--auth-gap']![0]!;
    expect(pixels(blockAfter(css, short), 'padding-bottom')).toBeLessThan(top);
    expect(css.indexOf(short)).toBeGreaterThan(css.indexOf('\n.auth-shell__zone {'));
  });

  it('keeps the mascot inside the window above the card', () => {
    for (const block of [
      topRule('.auth-shell'),
      blockAfter(css, COMPACT),
      blockAfter(css, TIGHT),
      blockAfter(css, PHONE),
      blockAfter(css, TALL_FORM),
    ]) {
      const { '--auth-gap': gap, '--auth-peek-rise': rise } = lengths(block);
      expect(rise![0]).toBeLessThanOrEqual(gap![0]!);
    }
  });

  it.each([
    ['default', '\n.auth-shell'],
    ['short phone', PHONE],
    ['tall form', TALL_FORM],
  ])('keeps the mascot legs above the phone card content in the %s step', (_name, opener) => {
    const step = lengths(blockAfter(css, opener));
    const legs = step['--auth-peek']![0]! - step['--auth-peek-rise']![0]!;
    expect(legs).toBeLessThanOrEqual(step['--auth-card-pad']![0]!);
  });

  it('keeps controls at 44px or more and leaves them alone in the height steps', () => {
    expect(pixels(topRule('.auth-input'), 'height')).toBeGreaterThanOrEqual(44);
    expect(pixels(topRule('.auth-btn'), 'height')).toBeGreaterThanOrEqual(44);
    expect(pixels(topRule('.auth-reveal'), 'height')).toBeGreaterThanOrEqual(44);
    expect(pixels(topRule('.auth-link'), 'min-height')).toBeGreaterThanOrEqual(44);
    expect(pixels(topRule('.auth-remember'), 'min-height')).toBeGreaterThanOrEqual(44);
    for (const query of [COMPACT, TIGHT, PHONE]) {
      expect(blockAfter(css, query)).not.toMatch(/\.auth-(?:input|btn|reveal|link|remember)/);
    }
  });

  it('lets the page scroll instead of clipping, nesting a scroller or scaling the card', () => {
    const cardRules = Array.from(
      css.matchAll(/\.auth-(?:card|shell__zone)\s*\{([^}]*)\}/g),
      (match) => match[1]!,
    );
    expect(cardRules.length).toBeGreaterThan(0);
    for (const body of cardRules) {
      expect(body).not.toMatch(
        /(?:^|\s)(?:overflow[\w-]*|max-height|height|zoom|scale|transform):/,
      );
    }
  });
});
