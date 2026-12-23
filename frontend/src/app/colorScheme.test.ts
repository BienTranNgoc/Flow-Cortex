import { readdirSync, readFileSync } from 'node:fs';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');

const srcDir = '../';
const sharedTokensPath = '../../../packages/ui-kit/src/styles/tokens.css';
const stylesheets = readdirSync(new URL(srcDir, import.meta.url), {
  recursive: true,
  encoding: 'utf8',
}).filter((file) => file.endsWith('.css') && !file.endsWith('tokens.css'));

function rule(css: string, selector: string): string {
  const match = new RegExp(
    `(?:^|\\n)\\s*${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*\\{([^}]*)\\}`,
  ).exec(css);
  return match?.[1] ?? '';
}

const COLOUR_LITERAL = /#[0-9a-fA-F]{3,8}\b|rgba?\(|hsla?\(/;

describe('colour scheme', () => {
  it('advertises light + dark to the browser and the shared tokens default to light', () => {
    expect(read('../../index.html')).toMatch(
      /<meta name="color-scheme" content="light dark" \/>/,
    );
    const localTokens = read('../styles/tokens.css');
    const sharedTokens = read(sharedTokensPath);
    expect(localTokens).toMatch(/@import\s+['"]@flow-cortex\/ui-kit\/styles\/tokens\.css['"];/);
    expect(rule(sharedTokens, ':root')).toMatch(/color-scheme:\s*light;/);
    expect(sharedTokens).toMatch(/\[data-theme=['"]dark['"]\]/);
  });

  it('applies the stored theme before the app bundle loads, with the key the app writes', () => {
    const html = read('../../index.html');
    const initAt = html.indexOf('<script src="/theme-init.js"></script>');
    expect(initAt).toBeGreaterThan(-1);
    expect(initAt).toBeLessThan(html.indexOf('<script type="module"'));

    const storageKey = /storageKey:\s*'([^']+)'/.exec(read('./useTheme.ts'))?.[1];
    expect(storageKey).toBeDefined();
    expect(read('../../public/theme-init.js')).toContain(`localStorage.getItem('${storageKey}')`);
  });

  it('uses dedicated palette overrides for the dark theme and keeps --auth-* fixed light', () => {
    const localTokens = read('../styles/tokens.css');
    const sharedTokens = read(sharedTokensPath);
    expect(sharedTokens).not.toMatch(/:root\s*\{[^}]*color-scheme:\s*dark/);
    expect(sharedTokens).toMatch(/:root\[data-theme=['"]dark['"]\][\s\S]*color-scheme:\s*dark;/);
    expect(localTokens.replace(/\/\*[\s\S]*?\*\//g, '')).not.toMatch(/\[data-theme=['"]dark['"]\]/);
  });

  it('paints the page and button text from tokens', () => {
    const css = read('./base.css');

    expect(rule(css, 'body')).toMatch(/background:\s*var\(--paper\);/);
    expect(rule(css, 'body')).toMatch(/color:\s*var\(--ink\);/);
    expect(rule(css, 'button')).toMatch(/color:\s*inherit;/);
    expect(rule(css, 'button')).toMatch(/background:\s*var\(--btn-bg\);/);
  });

  it('lets the auth screens opt into a light scheme locally', () => {
    expect(rule(read('../features/auth/AuthShell.css'), '.auth-shell')).toMatch(
      /color-scheme:\s*light;/,
    );
  });

  it('keeps an opaque --auth-card fallback and never lets the auth card drop below 90%', () => {
    const css = read('../features/auth/AuthShell.css');
    expect(rule(css, '.auth-card')).toMatch(/background-color:\s*var\(--auth-card\);/);
    const cardRules = Array.from(css.matchAll(/(?:^|\n)\.auth-card\s*\{([^}]*)\}/g), (m) => m[1]);
    const stops = cardRules.flatMap((body) =>
      Array.from(body!.matchAll(/var\(--auth-card\)\s+(\d+)%/g), (m) => Number(m[1])),
    );
    expect(stops.length).toBeGreaterThan(0);
    expect(Math.min(...stops)).toBeGreaterThanOrEqual(90);
  });

  it('presses the reveal toggle to 0.98 and keeps it centred without scaling under reduced motion', () => {
    const css = read('../features/auth/AuthShell.css');
    const pressed = '.auth-shell .auth-reveal:active:not(:disabled)';

    expect(rule(css, pressed)).toMatch(/transform:\s*translateY\(-50%\)\s+scale\(0\.98\);/);

    const reduced = css.slice(css.indexOf('@media (prefers-reduced-motion: reduce)'));
    expect(reduced).toMatch(
      /\.auth-shell \.auth-reveal:active:not\(:disabled\)\s*\{\s*transform:\s*translateY\(-50%\);\s*\}/,
    );
  });

  it('finds the member stylesheets', () => {
    expect(stylesheets.length).toBeGreaterThanOrEqual(2);
  });

  it.each(stylesheets)('%s holds no colour literal', (file) => {
    expect(read(`../${file}`)).not.toMatch(COLOUR_LITERAL);
  });
});
