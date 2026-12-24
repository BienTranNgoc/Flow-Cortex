import { render, screen } from '@testing-library/react';
import { readFileSync } from 'node:fs';
import postcss, { type AtRule, type Node } from 'postcss';
import i18n from '../../../lib/i18n';
import enAuth from '../../../locales/en/auth.json';
import viAuth from '../../../locales/vi/auth.json';
import { AuthShell } from '../AuthShell';
import * as christmasArt from './christmas';
import type { SeasonArt, SeasonLook } from './season';
import * as tetArt from './tet';

const looks: [SeasonLook, SeasonArt][] = [
  ['christmas', christmasArt],
  ['tet', tetArt],
];

const promo = { tag: 'promo tag', big: 'promo big', sub: 'promo sub', rows: [] };

// Vite rewrites a literal `new URL('./x.css', import.meta.url)`; variable paths stay file URLs.
const cssPath = './seasonal.css';
const css = postcss.parse(readFileSync(new URL(cssPath, import.meta.url), 'utf8'));

function underNoPreference(node: Node): boolean {
  for (let at = node.parent as Node | undefined; at; at = at.parent as Node | undefined) {
    if (at.type === 'atrule' && (at as AtRule).params.includes('no-preference')) return true;
  }
  return false;
}

describe.each(looks)('%s look', (look, art) => {
  beforeEach(async () => {
    await i18n.changeLanguage('vi');
  });

  afterEach(async () => {
    await i18n.changeLanguage('en');
  });

  it('shows its greeting and no offer', () => {
    const { container } = render(
      <AuthShell promo={promo} season={{ look, art }}>
        {null}
      </AuthShell>,
    );
    const words = viAuth.shell.season[look];

    expect(screen.getByText(words.badge)).toBeInTheDocument();
    expect(screen.getByText(words.headline.line1)).toBeInTheDocument();
    expect(screen.getByText(words.headline.line2)).toBeInTheDocument();
    expect(screen.getByText(words.lede)).toBeInTheDocument();
    expect(screen.queryByText(viAuth.shell.badge.offer)).not.toBeInTheDocument();
    for (const chip of Object.values(viAuth.shell.chips)) {
      expect(screen.queryByText(chip)).not.toBeInTheDocument();
    }
    expect(container.querySelector('.auth-promo')).toBeNull();
    expect(container.querySelector('img')).toBeNull();
  });

  it('hides its art from assistive technology and puts a hat on the card mascot', () => {
    const { container } = render(<AuthShell season={{ look, art }}>{null}</AuthShell>);
    const drawings = container.querySelectorAll('svg.auth-deco, svg.auth-stage__art');

    expect(drawings).toHaveLength(3);
    for (const drawing of drawings) {
      expect(drawing).toHaveAttribute('aria-hidden', 'true');
    }
    expect(container.querySelector('.nodi-peek__hat')).not.toBeNull();
  });

  it('shows neither the default banner nor any words while its art loads', () => {
    const { container } = render(<AuthShell season={{ look, art: null }}>{null}</AuthShell>);

    expect(container.querySelector('.auth-shell')).toHaveAttribute('data-look', look);
    expect(container.querySelector('img')).toBeNull();
    expect(container.querySelector('.auth-stage__copy')).toBeNull();
    expect(container.querySelector('.auth-stage__chip')).toBeNull();
  });

  it.each([
    ['vi', viAuth],
    ['en', enAuth],
  ])('names no price, amount or deadline in %s', (_locale, auth) => {
    const words = auth.shell.season[look];
    const text = [words.badge, words.headline.line1, words.headline.line2, words.lede].join(' ');
    expect(text).not.toMatch(/[\d%$€₫]|VND|credit|điểm/i);
  });
});

describe('seasonal styles', () => {
  it('lets no pointer reach the decoration', () => {
    const rule = css.toString().match(/\.auth-season__art,\s*\.auth-deco\s*\{([^}]*)\}/)?.[1];
    expect(rule).toMatch(/pointer-events:\s*none;/);
  });

  it('animates only when motion is not reduced', () => {
    let animations = 0;
    css.walkDecls(/^animation/, (declaration) => {
      animations += 1;
      expect(underNoPreference(declaration), declaration.toString()).toBe(true);
    });
    expect(animations).toBeGreaterThan(0);
  });
});
