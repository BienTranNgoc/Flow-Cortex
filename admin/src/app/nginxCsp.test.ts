import { readFileSync } from 'node:fs';

// Variable path keeps a file:// URL instead of triggering Vite's literal asset-URL rewrite.
const nginxConfPath = '../../nginx.conf.template';
const nginxConf = readFileSync(new URL(nginxConfPath, import.meta.url), 'utf8');

function extractCspDirectives(config: string): string[] {
  const match = /add_header\s+Content-Security-Policy\s+"([^"]+)"\s+always;/.exec(config);
  if (!match?.[1]) throw new Error('Content-Security-Policy header not found in nginx.conf.template');
  return match[1]
    .split(';')
    .map((part) => part.trim())
    .filter(Boolean);
}

describe('admin nginx Content-Security-Policy', () => {
  it('permits self-hosted data-URI fonts while keeping baseline restrictions', () => {
    const directives = extractCspDirectives(nginxConf);

    expect(directives).toContain("font-src 'self' data:");
    expect(directives).toContain("default-src 'self'");
    expect(directives).toContain("img-src 'self' data: ${MEDIA_ORIGIN}");
    expect(directives).toContain("media-src 'self' ${MEDIA_ORIGIN}");
    expect(directives).toContain("connect-src 'self' ${MEDIA_ORIGIN}");
    expect(directives).toContain("frame-ancestors 'none'");
    expect(directives).toContain("object-src 'none'");
    expect(directives).toContain("base-uri 'none'");
  });
});
