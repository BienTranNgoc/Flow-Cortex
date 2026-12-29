import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { ruleOf } from '../../test/cssRules';

const css = readFileSync(resolve(process.cwd(), 'src/features/film/film.css'), 'utf8');

/** jsdom lays nothing out, so the rules that keep 375 px free of sideways scroll are read. */
describe('film pages at 375 px', () => {
  it.each(['.film-start', '.film-page', '.film-stage', '.film-work', '.film-tabpanel'])(
    'lets the column of %s shrink below its content',
    (selector) => {
      expect(ruleOf(css, selector)).toContain('grid-template-columns: minmax(0, 1fr);');
    },
  );

  it.each(['.film-box__edge', '.film-head', '.film-controls', '.film-facts'])(
    'wraps %s',
    (selector) => {
      expect(ruleOf(css, selector)).toContain('flex-wrap: wrap;');
    },
  );

  it('scrolls only the strip sideways', () => {
    expect(ruleOf(css, '.film-strip')).toContain('overflow-x: auto;');
    expect(css.match(/overflow-x:/g)).toHaveLength(1);
  });

  it('lets the talk with the assistant shrink and break long words', () => {
    const rule = ruleOf(css, '.film-page .film-assistant');
    expect(rule).toContain('grid-template-columns: minmax(0, 1fr);');
    expect(rule).toContain('overflow-wrap: anywhere;');
    for (const selector of ['.film-talk', '.film-talk__reply', '.film-proposal']) {
      expect(ruleOf(css, selector), selector).toContain('grid-template-columns: minmax(0, 1fr);');
    }
    expect(ruleOf(css, '.film-assistant__head')).toContain('flex-wrap: wrap;');
  });

  it('ends the column of the assistant at the lower edge of the window', () => {
    expect(ruleOf(css, '.film-column')).toContain(
      'height: calc(100dvh - var(--film-column-top, 12rem) - var(--sp-4));',
    );
  });

  it('keeps an upright player inside the screen', () => {
    expect(ruleOf(css, '.film-page--upright .film-screen')).toContain(
      'width: min(100%, 70dvh * 9 / 16);',
    );
  });

  it('keeps touch targets at 44 px', () => {
    for (const selector of ['.film-btn', '.film-tabs button', '.film-tile']) {
      expect(ruleOf(css, selector), selector).toContain('min-height: var(--hit-min);');
    }
    expect(ruleOf(css, '.film-icon-btn')).toContain('width: var(--hit-min);');
  });
});
