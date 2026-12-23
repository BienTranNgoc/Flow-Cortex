export const SCHEMES = ['light', 'dark'] as const;
export type Scheme = (typeof SCHEMES)[number];

export function extractCssBlock(css: string, openerPattern: RegExp): string {
  const opener = openerPattern.exec(css);
  if (!opener) return '';
  return css.slice(opener.index + opener[0].length, css.indexOf('\n}', opener.index));
}

export function loadTokenBlocks(sharedCss: string, localCss = ''): Record<Scheme, string> {
  const light = `${extractCssBlock(sharedCss, /(?:^|\n):root\s*\{/)}\n${extractCssBlock(localCss, /(?:^|\n):root\s*\{/)}`;
  const dark = `${extractCssBlock(sharedCss, /(?:^|\n):root\[data-theme='dark'\]\s*\{/)}\n${extractCssBlock(localCss, /(?:^|\n):root\[data-theme='dark'\]\s*\{/)}`;
  if (!light.trim()) throw new Error(':root block not found in tokens.css');
  if (!dark.trim()) throw new Error('dark block not found in tokens.css');
  return { light, dark };
}

export function createTokenResolver(blocks: Record<Scheme, string>, preferredPrefix = '') {
  function declared(name: string, scheme: Scheme): string | undefined {
    const find = (source: string) =>
      new RegExp(`(?:^|\\s)--${name}:\\s*([^;]+);`).exec(source)?.[1]?.trim();
    return find(blocks[scheme]) ?? (scheme === 'dark' ? find(blocks.light) : undefined);
  }

  function raw(name: string, scheme: Scheme): string {
    const value = declared(name, scheme);
    if (!value) throw new Error(`token --${name} not declared`);
    return value;
  }

  function resolve(fullName: string, scheme: Scheme): string {
    const value = raw(fullName, scheme);
    const alias = /^var\(--([\w-]+)\)$/.exec(value)?.[1];
    return alias ? resolve(alias, scheme) : value;
  }

  function token(name: string, scheme: Scheme): string {
    const fullName =
      preferredPrefix && declared(`${preferredPrefix}${name}`, scheme) !== undefined
        ? `${preferredPrefix}${name}`
        : name;
    return resolve(fullName, scheme);
  }

  return { declared, raw, token };
}

export function relativeLuminance(hex: string): number {
  if (!/^#[0-9a-fA-F]{6}$/.test(hex)) throw new Error(`not a six-digit hex colour: ${hex}`);
  const linear = (start: number) => {
    const c = parseInt(hex.slice(start, start + 2), 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  };
  return 0.2126 * linear(1) + 0.7152 * linear(3) + 0.0722 * linear(5);
}

export function contrastRatio(a: string, b: string): number {
  const la = relativeLuminance(a);
  const lb = relativeLuminance(b);
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
}

export function mixHex(top: string, bottom: string, pct: number): string {
  const channel = (start: number) => {
    const t = parseInt(top.slice(start, start + 2), 16);
    const b = parseInt(bottom.slice(start, start + 2), 16);
    return Math.round((pct / 100) * t + (1 - pct / 100) * b)
      .toString(16)
      .padStart(2, '0');
  };
  return `#${channel(1)}${channel(3)}${channel(5)}`;
}
