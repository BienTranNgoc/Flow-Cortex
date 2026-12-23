/** Where every link to top up leads, whichever way to pay is on. */
export const TOPUP_ENTRY_PATH = '/billing/topup';
/** The VietQR orders: one order lives below this address. */
export const TOPUPS_PATH = '/billing/topups';

// One leading "/", not "//" or "/\"; control characters are refused because URL parsing drops them.
// eslint-disable-next-line no-control-regex
const APP_PATH = /^\/(?![/\\])[^\u0000-\u001f]*$/;

export function safeReturnPath(value: string | null): string | null {
  return value !== null && APP_PATH.test(value) ? value : null;
}

export function withReturn(path: string, returnTo: string | null): string {
  return returnTo ? `${path}?returnTo=${encodeURIComponent(returnTo)}` : path;
}

/** Lowest price per credit; a tie goes to the package with more credits. */
export function bestValueId(
  packages: readonly { id: string; priceVnd: number; credits: number }[],
): string | null {
  let best: (typeof packages)[number] | undefined;
  for (const pack of packages) {
    const dearer = best ? pack.priceVnd * best.credits - best.priceVnd * pack.credits : -1;
    if (dearer < 0 || (dearer === 0 && best && pack.credits > best.credits)) best = pack;
  }
  return best?.id ?? null;
}

/** Time left by the server's clock; only the time passed since the answer arrived is local. */
export function remainingMs(
  order: { serverTime: string; expiresAt: string },
  receivedAt: number,
  now: number,
): number {
  const atReceipt = Date.parse(order.expiresAt) - Date.parse(order.serverTime);
  return Math.max(0, atReceipt - Math.max(0, now - receivedAt));
}

export function formatClock(ms: number): string {
  const seconds = Math.ceil(ms / 1000);
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${pad(Math.floor(seconds / 60))}:${pad(seconds % 60)}`;
}
