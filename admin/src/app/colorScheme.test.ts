import { readFileSync } from 'node:fs';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');
const sharedTokensPath = '../../../packages/ui-kit/src/styles/tokens.css';

function rule(css: string, selector: string): string {
  const match = new RegExp(
    `(?:^|\\n)\\s*${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*\\{([^}]*)\\}`,
  ).exec(css);
  return match?.[1] ?? '';
}

describe('colour scheme', () => {
  it('defaults to light via the shared SSOT tokens with zero duplicated hex values in admin wrapper', () => {
    const localTokens = read('../styles/tokens.css');
    const sharedTokens = read(sharedTokensPath);

    expect(localTokens).toMatch(/@import\s+['"]@flow-cortex\/ui-kit\/styles\/tokens\.css['"];/);
    expect(localTokens).toMatch(/--admin-paper:\s*var\(--paper\);/);
    expect(localTokens).not.toMatch(/#[0-9a-fA-F]{3,8}\b/);
    expect(rule(sharedTokens, ':root')).toMatch(/color-scheme:\s*light;/);
    expect(rule(sharedTokens, ':root')).toMatch(/--paper:\s*#f7f8fa;/);
    expect(sharedTokens).toMatch(/:root\[data-theme=['"]dark['"]\][\s\S]*color-scheme:\s*dark;/);
  });

  it('paints its own page background and button surface from tokens', () => {
    const css = read('../styles/base.css');

    expect(rule(css, 'body')).toMatch(/background:\s*var\(--admin-paper\)/);
    expect(rule(css, 'body')).toMatch(/color:\s*var\(--admin-ink\)/);
    expect(rule(css, '.cortex-admin-btn')).toMatch(/background:\s*var\(--admin-btn-bg\)/);
    expect(rule(css, '.cortex-admin-btn')).toMatch(/color:\s*var\(--admin-ink\)/);
  });

  it('applies the saved theme from a first-party script that loads before the bundle and falls back to light', () => {
    const html = read('../../index.html');
    const init = read('../../public/theme-init.js');
    const useThemeSrc = read('./useTheme.ts');

    expect(html).toMatch(/<meta name="color-scheme" content="light dark" \/>/);
    expect(html.indexOf('src="/theme-init.js"')).toBeGreaterThan(-1);
    expect(html.indexOf('src="/theme-init.js"')).toBeLessThan(html.indexOf('src="/src/main.tsx"'));
    expect(init).toContain("'flow-cortex:admin:theme'");
    expect(init).toMatch(/if\s*\(!theme\)\s*theme\s*=\s*'light';/);
    expect(useThemeSrc).toContain("storageKey: 'flow-cortex:admin:theme'");
    expect(useThemeSrc).toContain("systemDefault: 'light'");
  });
});
