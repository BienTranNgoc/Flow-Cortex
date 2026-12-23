import { readdirSync, readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { cn } from '../lib/cn';

// A variable path stays a file URL; Vite rewrites a literal one.
const here = './';
const tokensPath = '../styles/tokens.css';
const folder = new URL(here, import.meta.url);
const REDUCED = '@media (prefers-reduced-motion: reduce) {';

interface Rule {
  readonly selectors: string[];
  readonly body: string;
}

function read(path: string): string {
  return readFileSync(new URL(path, folder), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
}

/** The innermost rules, without keyframes; none of these selectors has a comma inside brackets. */
function rulesIn(css: string): Rule[] {
  const flat = css.replace(/@keyframes [\w-]+ \{(?:[^{}]*\{[^{}]*\})*\s*\}/g, '');
  return [...flat.matchAll(/([^{}]+)\{([^{}]*)\}/g)].map(([, selector = '', body = '']) => ({
    selectors: selector.split(',').map((part) => part.trim()),
    body,
  }));
}

/** Every declaration under this exact selector, reduced motion aside. */
function bodyOf(file: string, selector: string): string {
  const [usual = ''] = read(file).split(REDUCED);
  const bodies = rulesIn(usual)
    .filter(({ selectors }) => selectors.includes(selector))
    .map(({ body }) => body);
  if (bodies.length === 0) throw new Error(`no ${selector} in ${file}`);
  return bodies.join('');
}

const files = readdirSync(folder)
  .filter((file) => file.endsWith('.css'))
  .sort((a, b) => a.localeCompare(b));

describe('component styles', () => {
  it('finds the stylesheets', () => {
    expect(files).toContain('Button.css');
  });

  it.each(files)('%s reads only declared tokens', (file) => {
    const css = read(file);
    const declared = new Set(
      [...`${read(tokensPath)}${css}`.matchAll(/\s(--[\w-]+):/g)].map(([, name]) => name),
    );
    const missing = [...css.matchAll(/var\((--[\w-]+)/g)]
      .map(([, name]) => name)
      .filter((name) => !declared.has(name));
    expect(missing).toEqual([]);
  });

  it.each(files)('%s keeps its class names through cn', (file) => {
    const names = [...read(file).matchAll(/\.(fc-[\w-]+)/g)].map(([, name = '']) => name);
    const unique = [...new Set(names)];
    expect(unique.length).toBeGreaterThan(0);
    expect(cn(unique)).toBe(unique.join(' '));
  });

  it.each(files)('%s stops all movement when the system asks for less', (file) => {
    const [usual = '', reduced = ''] = read(file).split(REDUCED);
    const moves = /(?:^|[\s;])(?:animation|transition|transform):(?!\s*none)/;
    const moving = rulesIn(usual)
      .filter(({ body }) => moves.test(body))
      .flatMap(({ selectors }) => selectors);
    const stilled = rulesIn(reduced)
      .filter(({ body }) => /(?:animation|transition|transform): none/.test(body))
      .flatMap(({ selectors }) => selectors);
    expect(moving.filter((selector) => !stilled.includes(selector))).toEqual([]);
  });

  it.each([
    ['Button.css', '.fc-button.fc-button', 'min-height: var(--fc-control);'],
    ['Button.css', '.fc-button.fc-button', '--fc-control: var(--control-h);'],
    ['Button.css', '.fc-button.fc-button--sm', '--fc-control: var(--control-h-sm);'],
    ['Button.css', '.fc-button.fc-button--lg', '--fc-control: var(--hit-min);'],
    ['Button.css', '.fc-button.fc-icon-button', 'width: var(--fc-control);'],
    ['Chip.css', '.fc-chip', 'min-height: var(--control-h);'],
    ['Tabs.css', '.fc-tabs__tab', 'min-height: var(--control-h-sm);'],
    ['Textarea.css', '.fc-textarea__field.fc-textarea__field', 'min-height: var(--control-h);'],
  ])('%s sizes the target of %s with %s', (file, selector, declaration) => {
    expect(bodyOf(file, selector)).toContain(declaration);
  });

  it('grows those sizes to 44px on touch and below 1024px', () => {
    const tokens = read(tokensPath);
    const start = tokens.indexOf('@media (any-pointer: coarse), (max-width: 1023px) {');
    expect(start).toBeGreaterThan(-1);
    expect(tokens).toContain('--hit-min: 2.75rem;');
    expect(tokens.slice(start)).toContain('--control-h: var(--hit-min);');
    expect(tokens.slice(start)).toContain('--control-h-sm: var(--hit-min);');
  });

  // Unlayered, any value beats the reset the member app gives a bare button, but it has to be set.
  it.each([
    ['Button.css', '.fc-button.fc-button'],
    ['Chip.css', '.fc-chip'],
    ['Tabs.css', '.fc-tabs__tab'],
  ])('%s replaces the reset of a bare button', (file, selector) => {
    const body = bodyOf(file, selector);
    expect(body).toContain('min-width: 0;');
    expect(body).toContain('opacity: 1;');
    expect(body).toContain('transform: none;');
    expect(body).toContain('transition:');
    expect(read(file)).toContain('margin: 0;');
  });

  it.each(['Button.css', 'Chip.css'])('%s lets a utility class set the margin', (file) => {
    const css = read(file);
    expect(css).toMatch(/@layer components \{\s*\.fc-[a-z]+ \{\s*margin: 0;\s*\}\s*\}/);
    expect(css.match(/margin/g)).toHaveLength(1);
  });

  it('scrolls the body of a dialog, not the dialog', () => {
    expect(bodyOf('Dialog.css', '.fc-dialog')).toMatch(/max-height: [\s\S]*overflow: hidden;/);
    expect(bodyOf('Dialog.css', '.fc-dialog__body')).toContain('overflow-y: auto;');
    expect(bodyOf('Dialog.css', '.fc-dialog__footer')).toContain('flex: none;');
  });
});
