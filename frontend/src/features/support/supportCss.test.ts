import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// vitest runs from the app directory
const supportCss = readFileSync(resolve(process.cwd(), 'src/features/support/support.css'), 'utf8');
const supportsBlock =
  supportCss.match(/@supports selector\(:has\(\*\)\) \{([\s\S]*?)\n\}/)?.[1] ?? '';

describe('support.css launcher clearance', () => {
  it('moves the clearance onto the footer inside the app shell, in the :has() block only', () => {
    expect(supportsBlock).toMatch(
      /body\.support-widget-on:has\(\.app-shell\)\s*\{\s*padding-bottom:\s*0;/,
    );
    expect(supportsBlock).toMatch(
      /body\.support-widget-on \.app-shell \.cortex-footer\s*\{\s*padding-bottom:\s*calc\(0\.5rem \+ var\(--support-launcher-clearance\)\);/,
    );
    expect(supportCss.replace(supportsBlock, '')).not.toContain('.cortex-footer');
  });
});
