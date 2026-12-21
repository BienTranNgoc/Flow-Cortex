import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// vitest runs from the app directory
const supportCss = readFileSync(resolve(process.cwd(), 'src/features/support/support.css'), 'utf8');

describe('support.css compact floating launcher', () => {
  it('does not add bottom clearance padding onto body or the footer', () => {
    expect(supportCss).not.toContain('--support-launcher-clearance');
    expect(supportCss).not.toContain('.cortex-footer');
  });

  it('overrides the global button minimum target on the compact hide control', () => {
    expect(supportCss).toMatch(/\.support-launcher__hide\s*\{[\s\S]*?min-width:\s*20px;/);
    expect(supportCss).toMatch(/\.support-launcher__hide\s*\{[\s\S]*?min-height:\s*20px;/);
  });
});
