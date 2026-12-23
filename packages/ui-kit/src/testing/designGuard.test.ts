import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import {
  checkRecordFile,
  compareWithRecord,
  countKinds,
  formatRecord,
  undeclaredTokens,
  updatedRecord,
  type GuardKind,
  type GuardRecord,
} from './designGuard';

const COMMAND = 'UPDATE_DESIGN_GUARD=1 npm test -- designGuard';

const css = (text: string, file = 'src/a.css') => ({ file, text });
const tsx = (text: string, file = 'src/A.tsx') => ({ file, text });
const cssCount = (kind: GuardKind, text: string) => countKinds([css(text)])[kind]['src/a.css'] ?? 0;
const tsxCount = (kind: GuardKind, text: string) => countKinds([tsx(text)])[kind]['src/A.tsx'] ?? 0;

describe('design guard counts', () => {
  it.each<[GuardKind, string]>([
    ['raw-button', '<button type="button">x</button>'],
    ['raw-dialog', '<dialog\n  open />'],
    ['raw-table', '<table><tbody /></table>'],
    ['raw-heading', '<h1>x</h1>'],
  ])('counts a %s once per opening tag, in components only', (kind, code) => {
    expect(tsxCount(kind, code)).toBe(1);
    expect(countKinds([css('a { color: red; }'), tsx(code, 'src/A.test.tsx')])[kind]).toEqual({});
  });

  it('ignores comments, longer tag names and a wildcard in a string', () => {
    expect(tsxCount('raw-button', '/* <button> */ // <button>\n{/* <button> */}')).toBe(0);
    expect(tsxCount('raw-button', '<button-group /><button.Item />')).toBe(0);
    expect(tsxCount('raw-button', '<input accept="image/*" /><button /> /* end */')).toBe(1);
  });

  it.each<[GuardKind, string]>([
    ['font-size', 'font-size: 13px'],
    ['font-size', 'font-size: small'],
    ['font-size', 'font: 600 13px/1.4 sans-serif'],
    ['spacing', 'margin-top: 0.5rem'],
    ['spacing', 'padding: var(--sp-1) 6px 7px'],
    ['spacing', 'padding-inline: 1em'],
    ['spacing', 'gap: calc(var(--sp-1) + 2px)'],
    ['spacing', 'row-gap: 4px'],
    ['spacing', 'column-gap: min(2vw, var(--sp-3))'],
    ['radius', 'border-radius: 8px'],
    ['radius', 'border-top-left-radius: 8px'],
    ['z-index', 'z-index: 10'],
    ['page-width', 'max-width: 700px'],
    ['page-width', 'max-width: min(100%, 60rem)'],
  ])('counts one %s for `%s`', (kind, declaration) => {
    expect(cssCount(kind, `a { ${declaration}; }`)).toBe(1);
  });

  it.each<[GuardKind, string]>([
    ['font-size', 'font-size: var(--fs-sm)'],
    ['font-size', 'font-size: 100%'],
    ['font-size', 'font: inherit'],
    ['font-size', 'font: 600 var(--fs-sm) / 1.4 var(--font-sans)'],
    ['spacing', 'margin: 0 auto'],
    ['spacing', 'margin: calc(-1 * var(--sp-2)) 0px 50%'],
    ['spacing', 'padding: max(var(--sp-3), env(safe-area-inset-bottom))'],
    ['spacing', 'gap: normal'],
    ['radius', 'border-radius: inherit'],
    ['radius', 'border-radius: var(--radius-md) 0 / 50%'],
    ['z-index', 'z-index: auto'],
    ['z-index', 'z-index: var(--layer-dialog)'],
    ['page-width', 'max-width: 699px'],
    ['page-width', 'max-width: var(--content-max, 1200px)'],
    ['page-width', 'width: 900px'],
  ])('counts no %s for `%s`', (kind, declaration) => {
    expect(cssCount(kind, `a { ${declaration}; }`)).toBe(0);
  });

  it.each([
    '(min-width: 480px)',
    '(min-width: 48rem)',
    '(max-width: 767px)',
    '(max-width: 767.98px)',
    '(max-width: 1024px)',
    '(768px <= width < 1024px)',
    '(width <= 1439px)',
    '(hover: hover) and (max-height: 800px)',
  ])('accepts the media query %s', (query) => {
    expect(cssCount('breakpoint', `@media ${query} { a { color: red; } }`)).toBe(0);
  });

  it.each([
    ['(min-width: 767px)', 1],
    ['(max-width: 640px)', 1],
    ['(min-width: 721px) and (max-width: 1279px)', 2],
    ['(any-pointer: coarse), (max-width: 720px)', 1],
    ['(600px < width <= 56.25em)', 2],
  ])('counts the widths outside the four in %s', (query, expected) => {
    expect(cssCount('breakpoint', `@media ${query} { a { color: red; } }`)).toBe(expected);
  });

  it('leaves out the token file of the app and no other file of that name', () => {
    expect(countKinds([css('a { padding: 3px; }', 'src/styles/tokens.css')]).spacing).toEqual({});
    const nested = 'src/features/x/styles/tokens.css';
    expect(countKinds([css('a { padding: 3px; }', nested)]).spacing).toEqual({ [nested]: 1 });
  });
});

describe('design guard record', () => {
  const twoPaddings = 'a { padding: 3px; } b { padding: 5px; }';
  const onePadding = 'a { padding: 3px; }';
  const record: GuardRecord = { spacing: { 'src/a.css': 1, 'src/b.css': 1 } };

  it('is silent when every count matches', () => {
    const counts = countKinds([css(onePadding), css(onePadding, 'src/b.css')]);
    expect(compareWithRecord(counts, record, COMMAND)).toEqual([]);
  });

  it('names the file, the kind and the replacement when a count rises', () => {
    const counts = countKinds([css(twoPaddings), css(onePadding, 'src/b.css')]);
    expect(compareWithRecord(counts, record, COMMAND)).toEqual([
      'src/a.css: spacing, recorded 1, found 2; use a spacing token, var(--sp-*)',
    ]);
  });

  it('points a new raw button to the shared button once that kind is enforced', () => {
    const counts = countKinds([tsx('<button />')]);
    expect(compareWithRecord(counts, { 'raw-button': {} }, COMMAND, ['raw-button'])).toEqual([
      'src/A.tsx: raw-button, recorded 0, found 1; use the shared Button, ButtonLink or IconButton',
    ]);
    expect(compareWithRecord(counts, {}, COMMAND)).toEqual([]);
  });

  it('still fails for the file that got worse when another improved', () => {
    const counts = countKinds([css(twoPaddings)]);
    const lines = compareWithRecord(counts, record, COMMAND);
    expect(lines).toHaveLength(2);
    expect(lines[0]).toContain('src/a.css: spacing, recorded 1, found 2');
    expect(lines[1]).toContain('src/b.css: spacing, recorded 1, found 0');
    expect(() => updatedRecord(counts, record)).toThrow('src/a.css: spacing, recorded 1, found 2');
  });

  it('fails until the record is lowered and gives the command', () => {
    const counts = countKinds([css(onePadding)]);
    expect(compareWithRecord(counts, record, COMMAND)).toEqual([
      `src/b.css: spacing, recorded 1, found 0; lower the record from the repository root: ${COMMAND}`,
    ]);
    const lowered = updatedRecord(counts, record);
    expect(lowered.spacing).toEqual({ 'src/a.css': 1 });
    expect(compareWithRecord(counts, lowered, COMMAND)).toEqual([]);
  });

  it('records a kind the first time it is enforced and holds it from then on', () => {
    const first = updatedRecord(countKinds([css('a { color: red; }')]), {});
    expect(first).toEqual({ breakpoint: {}, 'font-size': {}, radius: {}, spacing: {} });
    expect(() => updatedRecord(countKinds([css(onePadding)]), first)).toThrow('src/a.css');
  });

  it('writes sorted keys, one file per line', () => {
    const counts = countKinds([css(onePadding, 'src/b.css'), css(onePadding, 'src/B.css')]);
    expect(formatRecord(updatedRecord(counts, {}, ['spacing']))).toBe(
      '{\n  "spacing": {\n    "src/B.css": 1,\n    "src/b.css": 1\n  }\n}\n',
    );
  });

  it('creates and lowers the record file, and leaves it untouched when a count would rise', () => {
    const dir = mkdtempSync(join(tmpdir(), 'design-guard-'));
    const recordPath = join(dir, 'record.json');
    const run = (text: string, update: boolean) =>
      checkRecordFile({ sources: [css(text)], recordPath, updateCommand: COMMAND, update });
    try {
      expect(run(twoPaddings, false)).toHaveLength(1);
      expect(run(twoPaddings, true)).toEqual([]);
      expect(run(onePadding, false)).toHaveLength(1);
      expect(run(onePadding, true)).toEqual([]);

      writeFileSync(recordPath, `${readFileSync(recordPath, 'utf8')}\n`);
      const before = readFileSync(recordPath, 'utf8');
      expect(() => run(twoPaddings, true)).toThrow('can only go down');
      expect(readFileSync(recordPath, 'utf8')).toBe(before);
    } finally {
      rmSync(dir, { recursive: true });
    }
  });
});

describe('undeclared tokens', () => {
  it('names the file, line and token', () => {
    expect(undeclaredTokens([css('a {\n  color: var(--missing);\n}')])).toEqual([
      'src/a.css:2 --missing',
    ]);
  });

  it('accepts a token declared in another stylesheet or in a component', () => {
    const use = css('a { color: var(--ink); width: var(--split); height: var(--set); }');
    expect(
      undeclaredTokens([
        use,
        css(':root { --ink: #000000; }', 'src/styles/tokens.css'),
        tsx("<a style={{ '--split': '50%' } as CSSProperties} />"),
        { file: 'src/b.ts', text: "el.style.setProperty('--set', '1px');" },
      ]),
    ).toEqual([]);
    expect(undeclaredTokens([use, tsx("style.getPropertyValue('--split')")])).toHaveLength(3);
  });

  it('reads a fallback only when the outer token is missing', () => {
    const declared = ':root { --known: red; }';
    const read = (value: string) => undeclaredTokens([css(`${declared} a { color: ${value}; }`)]);
    expect(read('var(--known, var(--missing))')).toEqual([]);
    expect(read('var(--missing, red)')).toEqual([]);
    expect(read('var(--missing, var(--known))')).toEqual([]);
    expect(read('var(--missing, var(--absent))')).toEqual(['src/a.css:1 --absent']);
    expect(read('color-mix(in srgb, var(--known) 5%, var(--absent))')).toHaveLength(1);
  });
});
